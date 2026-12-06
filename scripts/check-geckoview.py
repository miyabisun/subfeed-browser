#!/usr/bin/env python3
"""Check Mozilla Maven for a newer stable GeckoView version and optionally
update gradle/libs.versions.toml and bump gradle.properties appVersion."""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET

DEFAULT_METADATA_URL = (
    "https://maven.mozilla.org/maven2/org/mozilla/geckoview/"
    "geckoview-arm64-v8a/maven-metadata.xml"
)
GECKOVIEW_LINE_RE = re.compile(r'^(geckoview\s*=\s*")([^"]+)(")[ \t]*$', re.MULTILINE)
APP_VERSION_LINE_RE = re.compile(r"^(appVersion=)(\S+)[ \t]*$", re.MULTILINE)
VERSION_TOKEN_RE = re.compile(r"^\d+(?:\.\d+)+$")
SEMVER_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")
USER_AGENT = (
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"
)


def parse_current_geckoview(toml_text: str) -> str:
    """Extract the pinned GeckoView version from gradle/libs.versions.toml."""
    match = GECKOVIEW_LINE_RE.search(toml_text)
    if not match:
        raise ValueError("geckoview version entry not found in libs.versions.toml")
    return match.group(2).strip()


def version_key(version: str) -> tuple[int, ...]:
    """Convert a dotted numeric version string into a comparable tuple."""
    cleaned = version.strip()
    if not VERSION_TOKEN_RE.match(cleaned):
        raise ValueError(f"unsupported GeckoView version format: {version!r}")
    return tuple(int(part) for part in cleaned.split("."))


def parse_latest_geckoview(xml_text: str) -> str:
    """Extract the latest stable release version from Mozilla Maven metadata XML."""
    root = ET.fromstring(xml_text)
    versioning = root.find("versioning")
    if versioning is None:
        raise ValueError("missing <versioning> in maven-metadata.xml")
    for tag in ("release", "latest"):
        elem = versioning.find(tag)
        if elem is not None and elem.text and VERSION_TOKEN_RE.match(elem.text.strip()):
            return elem.text.strip()
    versions = [
        v.text.strip()
        for v in versioning.findall("./versions/version")
        if v.text and VERSION_TOKEN_RE.match(v.text.strip())
    ]
    if not versions:
        raise ValueError("no stable GeckoView versions found in maven-metadata.xml")
    return max(versions, key=version_key)


def is_newer_version(current: str, candidate: str) -> bool:
    """Return True only when candidate is strictly newer than current."""
    return version_key(candidate) > version_key(current)


def rewrite_geckoview_version(toml_text: str, new_version: str) -> str:
    """Replace only the geckoview version entry in gradle/libs.versions.toml."""
    version_key(new_version)
    updated, count = GECKOVIEW_LINE_RE.subn(rf"\g<1>{new_version}\g<3>", toml_text, count=1)
    if count != 1:
        raise ValueError("failed to rewrite geckoview entry in libs.versions.toml")
    return updated


def parse_app_version(props_text: str) -> str:
    """Extract appVersion from gradle.properties."""
    match = APP_VERSION_LINE_RE.search(props_text)
    if not match:
        raise ValueError("appVersion entry not found in gradle.properties")
    return match.group(2).strip()


def bump_patch_version(version: str) -> str:
    """Increment the patch component of an X.Y.Z semver string."""
    match = SEMVER_RE.match(version.strip())
    if not match:
        raise ValueError(f"unsupported appVersion format: {version!r}")
    major, minor, patch = (int(part) for part in match.groups())
    return f"{major}.{minor}.{patch + 1}"


def rewrite_app_version(props_text: str, new_version: str) -> str:
    """Replace only the appVersion entry in gradle.properties."""
    if not SEMVER_RE.match(new_version.strip()):
        raise ValueError(f"unsupported appVersion format: {new_version!r}")
    updated, count = APP_VERSION_LINE_RE.subn(rf"\g<1>{new_version.strip()}", props_text, count=1)
    if count != 1:
        raise ValueError("failed to rewrite appVersion entry in gradle.properties")
    return updated


def fetch_url(url: str) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=20) as resp:
        return resp.read().decode("utf-8")


def main(argv: list[str] | None = None) -> int:
    repo_root = pathlib.Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Check for newer stable GeckoView releases.")
    parser.add_argument(
        "--toml",
        default=str(repo_root / "gradle" / "libs.versions.toml"),
        help="Path to gradle/libs.versions.toml, or '-' to read from stdin.",
    )
    parser.add_argument(
        "--gradle-properties",
        default=str(repo_root / "gradle.properties"),
        help="Path to gradle.properties used with --bump-patch.",
    )
    parser.add_argument("--metadata-url", default=DEFAULT_METADATA_URL)
    parser.add_argument("--apply", action="store_true", help="Rewrite gradle/libs.versions.toml if newer.")
    parser.add_argument(
        "--bump-patch",
        action="store_true",
        help="Also increment gradle.properties appVersion patch when applying a newer GeckoView.",
    )
    parser.add_argument("--json", action="store_true", dest="as_json", help="Print status as JSON.")
    args = parser.parse_args(argv)

    if args.bump_patch and not args.apply:
        raise SystemExit("--bump-patch requires --apply")

    toml_text = sys.stdin.read() if args.toml == "-" else pathlib.Path(args.toml).read_text(encoding="utf-8")
    current = parse_current_geckoview(toml_text)
    latest = parse_latest_geckoview(fetch_url(args.metadata_url))
    newer = is_newer_version(current, latest)

    action = "up-to-date"
    output: dict[str, object] = {"current": current, "latest": latest, "newer": newer}
    if newer:
        action = "update-available"
        if args.apply:
            if args.toml == "-":
                raise SystemExit("--apply requires a file path for --toml")
            updated_toml = rewrite_geckoview_version(toml_text, latest)
            pathlib.Path(args.toml).write_text(updated_toml, encoding="utf-8")
            action = "applied"
            if args.bump_patch:
                props_path = pathlib.Path(args.gradle_properties)
                props_text = props_path.read_text(encoding="utf-8")
                current_app_version = parse_app_version(props_text)
                next_app_version = bump_patch_version(current_app_version)
                props_path.write_text(rewrite_app_version(props_text, next_app_version), encoding="utf-8")
                output["current_app_version"] = current_app_version
                output["next_app_version"] = next_app_version
                output["next_tag"] = f"v{next_app_version}"

    output["action"] = action
    if args.as_json:
        print(json.dumps(output, ensure_ascii=False))
    else:
        suffix = f" next_tag={output['next_tag']}" if "next_tag" in output else ""
        print(f"geckoview: current={current} latest={latest} action={action}{suffix}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

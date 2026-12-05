#!/usr/bin/env python3
"""Check Mozilla Maven for a newer stable GeckoView version and optionally
apply it to gradle/libs.versions.toml or file a ready task on task-server."""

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
GECKOVIEW_LINE_RE = re.compile(r'^(geckoview\s*=\s*")([^"]+)(")\s*$', re.MULTILINE)
VERSION_TOKEN_RE = re.compile(r"^\d+(?:\.\d+)+$")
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


def has_existing_update_task(search_hits: list[dict], latest: str) -> bool:
    """Return True if any existing task already tracks updating to latest."""
    for hit in search_hits:
        title = str(hit.get("title", ""))
        if latest in title:
            return True
    return False


def build_update_task_title(latest: str) -> str:
    return f"subfeed-browser: GeckoView を {latest} へ更新する"


def build_update_task_body(current: str, latest: str) -> str:
    return f"""## 目的

subfeed-browser のブラウザエンジン（GeckoView）を `{current}` から最新の stable バージョン `{latest}` へ更新し、検証して署名付き APK をリリースする。

## 手順

1. `python3 scripts/check-geckoview.py --apply` で `gradle/libs.versions.toml` の `geckoview` を `{latest}` へ更新する。
2. 新しい GeckoView が求める Kotlin バージョン・`compileSdk` に変更があれば `gradle/libs.versions.toml` と `app/build.gradle.kts` を合わせる。
3. `./gradlew verify` を通す（`spotlessCheck`・`lintDebug`・単体テスト・`extensionTest`・debug ビルド）。
4. PC エミュレーター（`ANDROID_SERIAL=emulator-5554 ./gradlew -Pabi=x86_64 :app:connectedDebugAndroidTest`）で、起動・一覧 → 視聴 → 戻る・ヘッダー・共有・再生サービスを未ログイン環境で検証する（実機のログインは消さない）。
5. `main` へマージ後、`bump-tag patch` でタグを push し、Release APK CI（GitHub Releases 公開）の成功を確認する。
6. 端末（Y700・スマホ）はアプリ内設定の「新バージョンの確認」から同一署名 APK を上書き更新し、視聴履歴から動画を開いて再生・戻る・ログイン維持を確かめる。

## 完了条件

- `gradle/libs.versions.toml` が `{latest}` へ更新され、`./gradlew verify` とエミュレーター端末テストが通っている
- `bump-tag patch` による GitHub Release（署名済み APK + `SHA256SUMS`）が公開されている
"""


def parse_mcp_response(raw_text: str) -> dict:
    """Parse either plain JSON or Streamable HTTP SSE data lines from task-server /mcp."""
    stripped = raw_text.strip()
    if stripped.startswith("{"):
        return json.loads(stripped)
    payloads = []
    for line in raw_text.splitlines():
        if line.startswith("data:"):
            data = line[len("data:") :].strip()
            if data:
                payloads.append(data)
    if not payloads:
        raise ValueError(f"empty MCP response: {raw_text!r}")
    return json.loads(payloads[-1])


class McpClient:
    def __init__(self, endpoint: str):
        self.endpoint = endpoint
        self.session_id: str | None = None
        self._next_id = 1

    def _post(self, payload: dict) -> dict | None:
        data = json.dumps(payload).encode("utf-8")
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
        }
        if self.session_id:
            headers["Mcp-Session-Id"] = self.session_id
        req = urllib.request.Request(self.endpoint, data=data, headers=headers, method="POST")
        with urllib.request.urlopen(req, timeout=15) as resp:
            sid = resp.headers.get("Mcp-Session-Id") or resp.headers.get("mcp-session-id")
            if sid:
                self.session_id = sid
            body = resp.read().decode("utf-8")
            if not body.strip():
                return None
            return parse_mcp_response(body)

    def initialize(self) -> None:
        self._post(
            {
                "jsonrpc": "2.0",
                "id": self._next_id,
                "method": "initialize",
                "params": {
                    "protocolVersion": "2025-03-26",
                    "capabilities": {},
                    "clientInfo": {"name": "subfeed-geckoview-check", "version": "1.0.0"},
                },
            }
        )
        self._next_id += 1
        try:
            self._post({"jsonrpc": "2.0", "method": "notifications/initialized"})
        except Exception:
            pass

    def call_tool(self, name: str, arguments: dict) -> dict:
        if not self.session_id:
            self.initialize()
        req_id = self._next_id
        self._next_id += 1
        resp = self._post(
            {
                "jsonrpc": "2.0",
                "id": req_id,
                "method": "tools/call",
                "params": {"name": name, "arguments": arguments},
            }
        )
        if not resp or "error" in resp:
            raise RuntimeError(f"MCP tool {name} failed: {resp}")
        result = resp.get("result", {})
        if result.get("isError"):
            raise RuntimeError(f"MCP tool {name} returned error: {result}")
        texts = [item.get("text", "") for item in result.get("content", []) if item.get("type") == "text"]
        if texts:
            return json.loads(texts[0])
        return result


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
    parser.add_argument("--metadata-url", default=DEFAULT_METADATA_URL)
    parser.add_argument("--apply", action="store_true", help="Rewrite gradle/libs.versions.toml if newer.")
    parser.add_argument(
        "--create-task-mcp",
        default=None,
        help="task-server MCP URL (e.g. http://homeserver:5005/mcp) to file a ready task when newer.",
    )
    parser.add_argument("--json", action="store_true", dest="as_json", help="Print status as JSON.")
    args = parser.parse_args(argv)

    toml_text = sys.stdin.read() if args.toml == "-" else pathlib.Path(args.toml).read_text(encoding="utf-8")
    current = parse_current_geckoview(toml_text)
    latest = parse_latest_geckoview(fetch_url(args.metadata_url))
    newer = is_newer_version(current, latest)

    action = "up-to-date"
    task_id = None
    if newer:
        action = "update-available"
        if args.apply:
            if args.toml == "-":
                raise SystemExit("--apply requires a file path for --toml")
            updated = rewrite_geckoview_version(toml_text, latest)
            pathlib.Path(args.toml).write_text(updated, encoding="utf-8")
            action = "applied"
        if args.create_task_mcp:
            client = McpClient(args.create_task_mcp)
            search = client.call_tool(
                "task_search",
                {"query": latest, "project": "miyabisun/subfeed-browser", "status": "all"},
            )
            hits = search.get("hits", [])
            if has_existing_update_task(hits, latest):
                action = "task-exists"
                task_id = hits[0].get("id")
            else:
                created = client.call_tool(
                    "task_create",
                    {
                        "title": build_update_task_title(latest),
                        "body": build_update_task_body(current, latest),
                        "project": "miyabisun/subfeed-browser",
                        "status": "ready",
                        "priority": 20,
                        "tags": ["release:patch", "geckoview"],
                    },
                )
                action = "task-created"
                task_id = created.get("id")

    output = {"current": current, "latest": latest, "newer": newer, "action": action}
    if task_id:
        output["task_id"] = task_id
    if args.as_json:
        print(json.dumps(output, ensure_ascii=False))
    else:
        suffix = f" (task={task_id})" if task_id else ""
        print(f"geckoview: current={current} latest={latest} action={action}{suffix}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

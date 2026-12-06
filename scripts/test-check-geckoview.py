#!/usr/bin/env python3
import importlib.util
import io
import json
import pathlib
import tempfile
import unittest
from unittest import mock

SCRIPT_PATH = pathlib.Path(__file__).with_name("check-geckoview.py")


def load_module():
    spec = importlib.util.spec_from_file_location("check_geckoview", SCRIPT_PATH)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


SAMPLE_TOML = """[versions]
agp = "9.5.1"
# GeckoView is the browser engine. This is the only place its version is written.
geckoview = "160.0.20261104181552"
kotlin = "2.4.21"
"""

SAMPLE_GRADLE_PROPERTIES = """org.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8
org.gradle.workers.max=4
android.useAndroidX=true
# The app's version. A release rewrites only this line.
appVersion=0.1.17
"""

SAMPLE_XML = """<?xml version='1.0' encoding='utf-8'?>
<metadata>
  <groupId>org.mozilla.geckoview</groupId>
  <artifactId>geckoview-arm64-v8a</artifactId>
  <versioning>
    <latest>161.0.20261130185826</latest>
    <release>161.0.20261130185826</release>
    <versions>
      <version>160.0.20261104181552</version>
      <version>161.0.20261130185826</version>
    </versions>
  </versioning>
</metadata>
"""


class CheckGeckoViewTest(unittest.TestCase):
    def test_parses_current_version_from_catalog(self):
        mod = load_module()
        self.assertEqual(mod.parse_current_geckoview(SAMPLE_TOML), "160.0.20261104181552")

    def test_parses_latest_release_from_maven_metadata(self):
        mod = load_module()
        self.assertEqual(mod.parse_latest_geckoview(SAMPLE_XML), "161.0.20261130185826")

    def test_compares_versions_numerically_and_blocks_downgrades(self):
        mod = load_module()
        self.assertTrue(mod.is_newer_version("160.0.20261104181552", "161.0.20261130185826"))
        self.assertTrue(mod.is_newer_version("160.0.20261104181552", "160.0.20261115000000"))
        self.assertFalse(mod.is_newer_version("160.0.20261104181552", "160.0.20261104181552"))
        self.assertFalse(mod.is_newer_version("161.0.20261130185826", "160.0.20261104181552"))
        self.assertTrue(mod.is_newer_version("99.0.20220328190900", "100.0.20220425210429"))

    def test_rewrites_only_geckoview_line(self):
        mod = load_module()
        updated = mod.rewrite_geckoview_version(SAMPLE_TOML, "161.0.20261130185826")
        self.assertIn('geckoview = "161.0.20261130185826"', updated)
        self.assertIn('agp = "9.5.1"', updated)
        self.assertIn('kotlin = "2.4.21"', updated)

    def test_parses_bumps_and_rewrites_app_version(self):
        mod = load_module()
        self.assertEqual(mod.parse_app_version(SAMPLE_GRADLE_PROPERTIES), "0.1.17")
        self.assertEqual(mod.bump_patch_version("0.1.17"), "0.1.18")
        self.assertEqual(mod.bump_patch_version("1.2.9"), "1.2.10")
        with self.assertRaises(ValueError):
            mod.bump_patch_version("0.1")
        with self.assertRaises(ValueError):
            mod.bump_patch_version("0.1.17-rc.1")

        updated = mod.rewrite_app_version(SAMPLE_GRADLE_PROPERTIES, "0.1.18")
        self.assertIn("appVersion=0.1.18\n", updated)
        self.assertIn("org.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8\n", updated)
        self.assertIn("# The app's version. A release rewrites only this line.\n", updated)

    def test_cli_apply_with_bump_patch_updates_both_files_when_newer(self):
        mod = load_module()
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            toml_path = root / "libs.versions.toml"
            props_path = root / "gradle.properties"
            toml_path.write_text(SAMPLE_TOML, encoding="utf-8")
            props_path.write_text(SAMPLE_GRADLE_PROPERTIES, encoding="utf-8")

            stdout = io.StringIO()
            with mock.patch.object(mod, "fetch_url", return_value=SAMPLE_XML), mock.patch("sys.stdout", stdout):
                code = mod.main(
                    [
                        "--toml",
                        str(toml_path),
                        "--gradle-properties",
                        str(props_path),
                        "--apply",
                        "--bump-patch",
                        "--json",
                    ]
                )
            self.assertEqual(code, 0)
            payload = json.loads(stdout.getvalue())
            self.assertEqual(
                payload,
                {
                    "current": "160.0.20261104181552",
                    "latest": "161.0.20261130185826",
                    "newer": True,
                    "action": "applied",
                    "current_app_version": "0.1.17",
                    "next_app_version": "0.1.18",
                    "next_tag": "v0.1.18",
                },
            )
            self.assertIn('geckoview = "161.0.20261130185826"', toml_path.read_text(encoding="utf-8"))
            self.assertIn("appVersion=0.1.18", props_path.read_text(encoding="utf-8"))

    def test_cli_up_to_date_leaves_files_untouched(self):
        mod = load_module()
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            toml_path = root / "libs.versions.toml"
            props_path = root / "gradle.properties"
            current_toml = SAMPLE_TOML.replace("160.0.20261104181552", "161.0.20261130185826")
            toml_path.write_text(current_toml, encoding="utf-8")
            props_path.write_text(SAMPLE_GRADLE_PROPERTIES, encoding="utf-8")

            stdout = io.StringIO()
            with mock.patch.object(mod, "fetch_url", return_value=SAMPLE_XML), mock.patch("sys.stdout", stdout):
                code = mod.main(
                    [
                        "--toml",
                        str(toml_path),
                        "--gradle-properties",
                        str(props_path),
                        "--apply",
                        "--bump-patch",
                        "--json",
                    ]
                )
            self.assertEqual(code, 0)
            payload = json.loads(stdout.getvalue())
            self.assertEqual(payload["newer"], False)
            self.assertEqual(payload["action"], "up-to-date")
            self.assertNotIn("next_app_version", payload)
            self.assertEqual(toml_path.read_text(encoding="utf-8"), current_toml)
            self.assertEqual(props_path.read_text(encoding="utf-8"), SAMPLE_GRADLE_PROPERTIES)


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
import importlib.util
import pathlib
import unittest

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

    def test_detects_existing_task_for_target_version(self):
        mod = load_module()
        hits = [
            {
                "id": "abc",
                "title": "subfeed-browser: GeckoView を 161.0.20261130185826 へ更新する",
                "status": "ready",
            }
        ]
        self.assertTrue(mod.has_existing_update_task(hits, "161.0.20261130185826"))
        self.assertFalse(mod.has_existing_update_task(hits, "162.0.20261228000000"))
        self.assertFalse(mod.has_existing_update_task([], "161.0.20261130185826"))

    def test_parses_mcp_sse_and_json_responses(self):
        mod = load_module()
        sse = 'data: \nid: 0\n\ndata: {"jsonrpc":"2.0","id":2,"result":{"ok":true}}\n\n'
        self.assertEqual(mod.parse_mcp_response(sse), {"jsonrpc": "2.0", "id": 2, "result": {"ok": True}})
        plain = '{"jsonrpc":"2.0","id":2,"result":{"ok":true}}'
        self.assertEqual(mod.parse_mcp_response(plain), {"jsonrpc": "2.0", "id": 2, "result": {"ok": True}})

    def test_builds_task_body_with_verification_and_release_steps(self):
        mod = load_module()
        body = mod.build_update_task_body("160.0.20261104181552", "161.0.20261130185826")
        self.assertIn("160.0.20261104181552", body)
        self.assertIn("161.0.20261130185826", body)
        self.assertIn("./gradlew verify", body)
        self.assertIn("connectedDebugAndroidTest", body)
        self.assertIn("bump-tag patch", body)


if __name__ == "__main__":
    unittest.main()

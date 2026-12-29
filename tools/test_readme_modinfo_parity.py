#!/usr/bin/env python3
"""README / mod.info version parity contract tests.

mod.info is what the game enforces (versionMin, ZBVersionMin/Max, mod
version); the README is what a player reads before installing. When the
two drift apart a player on an unsupported game build installs the mod
and only learns about it from the game's mod loader. Keep the three
version claims in the README pinned to mod.info.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
README = ROOT / "README.md"
MOD_INFO = ROOT / "Contents/mods/EmberRoutes/42/mod.info"


def parse_mod_info(text):
    info = {}
    for line in text.splitlines():
        if "=" in line:
            key, _, value = line.partition("=")
            info[key.strip()] = value.strip()
    return info


class ReadmeModInfoParityTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.readme = README.read_text(encoding="utf-8")
        cls.info = parse_mod_info(MOD_INFO.read_text(encoding="utf-8"))

    def test_game_build_minimum_matches_version_min(self):
        # versionMin=42.22.0 -> README must say Build 42.22, not an older build.
        major_minor = ".".join(self.info["versionMin"].split(".")[:2])
        self.assertIn(f"Build {major_minor}", self.readme)

    def test_mod_version_matches(self):
        self.assertIn(self.info["version"], self.readme)

    def test_zombiebuddy_version_matches(self):
        self.assertEqual(self.info["ZBVersionMin"], self.info["ZBVersionMax"])
        self.assertIn(f"ZombieBuddy {self.info['ZBVersionMin']}", self.readme)


if __name__ == "__main__":
    unittest.main()

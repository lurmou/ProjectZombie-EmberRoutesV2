#!/usr/bin/env python3
"""Static contract tests for SquadService persisted-store shape handling.

CI has no Lua runtime, so these guard the source-level contract that the
equivalent-transcription verification exercised: ensureStore must reset
any non-table persisted container (raw root, memberOrder, callsigns,
config, memberRoe, memberCqb, hud) to its default instead of raising on
first index/# /pairs, while well-formed and partial tables stay untouched.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SQUAD_SERVICE = (
    ROOT
    / "Contents/mods/EmberRoutes/42/media/lua/client/EmberRoutes/Squad/SquadService.lua"
)


class SquadStoreShapeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = SQUAD_SERVICE.read_text(encoding="utf-8")

    def test_root_and_containers_type_normalized(self):
        for field in ("raw", "raw.memberOrder", "raw.callsigns",
                      "raw.config", "raw.memberRoe", "raw.memberCqb",
                      "raw.hud"):
            self.assertIn(f'type({field}) ~= "table"', self.src, field)

    def test_no_nil_only_container_fallbacks_left(self):
        for field in ("memberOrder", "callsigns", "memberRoe", "memberCqb"):
            self.assertNotIn(f"raw.{field} = raw.{field} or {{}}", self.src, field)

    def test_defaults_kept(self):
        self.assertIn('formation = "WEDGE"', self.src)
        self.assertIn("visible = true", self.src)
        self.assertIn("if raw.hud.visible == nil then", self.src)


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Static contract tests for SmartZoningPresets.registerPreset normalization.

CI has no Lua runtime, so these guard the source-level contract that the
equivalent-transcription verification exercised: preset ids and groups are
normalized (trim + lowercase) exactly like Java
SmartZoningPolicy.registerPreset, so case/whitespace variants cannot become
separate Lua keys that collide on one Java id in unspecified pairs() order
during syncAllToJava; whitespace-only ids/groups are rejected instead of
being stored in Lua but ignored/defaulted in Java; NaN priority falls back
to the default instead of being stored.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PRESETS = (
    ROOT
    / "Contents/mods/EmberRoutes/42/media/lua/shared/EmberRoutes/Warehouse/SmartZoningPresets.lua"
)


class SmartZoningPresetsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = PRESETS.read_text(encoding="utf-8")

    def test_id_and_groups_normalized(self):
        self.assertIn("local function normalizeKey(value)", self.src)
        self.assertIn("trimmed:lower()", self.src)
        self.assertIn("local normId = normalizeKey(id)", self.src)
        self.assertIn("SmartZoningPresets.presets[normId]", self.src)
        self.assertIn("registerSmartZoningPreset(normId, groups, prio)", self.src)

    def test_groups_deduped_after_normalization(self):
        self.assertIn("local group = normalizeKey(list[i])", self.src)
        self.assertIn("not seen[group]", self.src)

    def test_nan_priority_falls_back_to_default(self):
        self.assertIn("if prio ~= prio then prio = 3 end", self.src)


if __name__ == "__main__":
    unittest.main()

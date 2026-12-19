#!/usr/bin/env python3
"""Static contract tests for the squad-wheel keybinding unbind path.

CI has no Lua runtime, so these guard the source-level contract that the
equivalent-transcription verification exercised: an explicit unbind
(getKey <= 0 with the binding entry registered) must yield 0 instead of
falling back to the default period key, and the wheel handler must treat
0 as disabled (a key==0 media-key event must not open the wheel).
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SQUAD_KEYS = (
    ROOT
    / "Contents/mods/EmberRoutes/42/media/lua/shared/EmberRoutes/Squad/SquadKeys.lua"
)
SQUAD_WHEEL = (
    ROOT
    / "Contents/mods/EmberRoutes/42/media/lua/client/EmberRoutes/UI/SquadWheel.lua"
)


class SquadKeysUnboundTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.keys = SQUAD_KEYS.read_text(encoding="utf-8")
        cls.wheel = SQUAD_WHEEL.read_text(encoding="utf-8")

    def test_unbound_returns_zero_when_entry_registered(self):
        self.assertIn("hasWheelKeyBinding()", self.keys)
        self.assertIn("return 0", self.keys)

    def test_default_fallback_kept_for_missing_entry_or_errors(self):
        self.assertIn("return resolveDefaultPeriodKey()", self.keys)

    def test_wheel_handler_treats_zero_as_disabled(self):
        self.assertIn("bindKey == 0", self.wheel)


if __name__ == "__main__":
    unittest.main()

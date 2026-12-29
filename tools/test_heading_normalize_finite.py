#!/usr/bin/env python3
"""Static contract tests for heading-direction normalization finiteness.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: Math.hypot returns
Infinity for infinite components, which passes a bare ``len > eps`` guard
and normalizes to NaN (Inf/Inf). Both pure heading entry points
(EmberLeaderTrail.seedHeadingIfUnset, SquadTacticalConfig.setHoldAnchor)
must require a finite length before dividing, and the trail seed must keep
the length in double so huge finite components do not overflow float.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TRAIL = ROOT / "java-src/src/main/java/emberroutes/npc/EmberLeaderTrail.java"
TACTICAL = ROOT / "java-src/src/main/java/emberroutes/npc/SquadTacticalConfig.java"


class HeadingNormalizeFiniteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.trail = TRAIL.read_text(encoding="utf-8")
        cls.tactical = TACTICAL.read_text(encoding="utf-8")

    def test_seed_heading_requires_finite_length(self):
        self.assertIn("double len = Math.hypot(fx, fy);", self.trail)
        self.assertIn("len > 1.0E-3 && Double.isFinite(len)", self.trail)
        self.assertNotIn("(float) Math.hypot(fx, fy)", self.trail)

    def test_hold_anchor_requires_finite_length(self):
        self.assertIn(
            "boolean usableDir = len > 1.0E-4 && Double.isFinite(len);",
            self.tactical,
        )


if __name__ == "__main__":
    unittest.main()

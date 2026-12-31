#!/usr/bin/env python3
"""Static contract tests for MeleeTargetSelector.angleToAzimuthIndex.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: normalizing an angle with
repeated ``while`` add/subtract of 2*pi never terminates for +/-Infinity
(and needs ~1.6e11 iterations for 1e12), hanging the main thread. The
reduction must be a single remainder operation with a non-finite guard,
matching NpcVirtualAim.normalizeRadians.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SELECTOR = (
    ROOT
    / "java-src/src/main/java/emberroutes/npc/combat/MeleeTargetSelector.java"
)


class AzimuthIndexFiniteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = SELECTOR.read_text(encoding="utf-8")

    def test_no_while_normalization(self):
        self.assertNotIn("while (norm < 0.0)", self.src)
        self.assertNotIn("while (norm >= Math.PI * 2.0)", self.src)

    def test_remainder_with_nonfinite_guard(self):
        self.assertIn("if (!Double.isFinite(angleRad)) {", self.src)
        self.assertIn("double norm = angleRad % (Math.PI * 2.0);", self.src)


if __name__ == "__main__":
    unittest.main()

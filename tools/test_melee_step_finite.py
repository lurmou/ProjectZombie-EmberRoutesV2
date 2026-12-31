#!/usr/bin/env python3
"""Static contract tests for CombatLocomotionSolver finite-input guards.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: a single non-finite frame
(target/slot +/-Infinity, NaN spacing parameters, NaN dt on the fallback
branch, NaN clock entering aim stance) used to write NaN into the persistent
estVel/outVel low-pass filters or aimStanceChangedSim, after which healthy
frames never recovered. Java Math.max/min propagate NaN, so clamping alone
is not a guard. Core inputs must be rejected before any state write, the
retention helper must treat NaN dt as a fallback, and already-poisoned
filters must heal.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOLVER = (
    ROOT
    / "java-src/src/main/java/emberroutes/npc/combat/CombatLocomotionSolver.java"
)


class MeleeStepFiniteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = SOLVER.read_text(encoding="utf-8")

    def test_core_inputs_rejected_before_state_write(self):
        self.assertIn("!Float.isFinite(targetX) || !Float.isFinite(targetY)", self.src)
        self.assertIn("!Float.isFinite(slotX) || !Float.isFinite(slotY)", self.src)
        self.assertIn("!Float.isFinite(idealMin) || !Float.isFinite(idealMax)", self.src)
        self.assertIn("!Double.isFinite(nowSim)", self.src)

    def test_retention_and_stance_nan_guards(self):
        self.assertIn("if (!(dtSec > 0.0))", self.src)
        self.assertIn("Float.isNaN(reliableRange)", self.src)
        self.assertIn("Float.isNaN(closingSpeed)", self.src)
        self.assertIn("Float.isFinite(enterStanceDist)", self.src)

    def test_poisoned_filters_heal_and_vec_truncated(self):
        self.assertIn("!Float.isFinite(state.estVelX)", self.src)
        self.assertIn("!Float.isFinite(state.outVelX)", self.src)
        self.assertIn("!Float.isFinite(vecX) || !Float.isFinite(vecY)", self.src)


if __name__ == "__main__":
    unittest.main()

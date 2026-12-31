#!/usr/bin/env python3
"""Static contract tests for SelfAidActionNode completion processing.

StateTreeRunner Phase 2 resolves the target path before Phase 3 ticks:
for the already-active leaf it asks canContinue, and a false answer exits
the node (closing its scope) before onTick ever runs. A BaseAction flips
to COMPLETED/FAILED inside the engine perform/stop callbacks, outside the
brain tick, so on the next tick a finished-but-unprocessed action must
still count as continuable; otherwise tickUnpacking/tickExecuting/
tickRepacking are unreachable in FIELD_AID mode (and in SINGLE mode once
the continue guard turns false), the return-to-bag bookkeeping is reset
by scope exit, and items unpacked from a bag are never put back.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NODE = (
    ROOT
    / "java-src/src/main/java/emberroutes/npc/brain/SelfAidActionNode.java"
)


class SelfAidCompletionTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = NODE.read_text(encoding="utf-8")
        start = cls.src.index("public boolean canContinue(BrainContext ctx)")
        end = cls.src.index("public void onEnter(BrainContext ctx, StateScope scope)")
        cls.can_continue = cls.src[start:end]

    def test_unprocessed_completion_keeps_node_active(self):
        # The finished action must be recognised before either mode's
        # running-only / guard-only continuation checks reject the node.
        self.assertIn("hasUnprocessedCompletion()", self.can_continue)
        self.assertLess(
            self.can_continue.index("hasUnprocessedCompletion()"),
            self.can_continue.index("continueGuard.test(ctx)"),
        )

    def test_completion_detection_covers_all_phases(self):
        start = self.src.index("private boolean hasUnprocessedCompletion()")
        end = self.src.index("public void onEnter(BrainContext ctx, StateScope scope)")
        body = self.src[start:end]
        self.assertIn("Phase.UNPACKING", body)
        self.assertIn("Phase.REPACKING", body)
        self.assertIn("Phase.EXECUTING", body)
        self.assertIn("transferAction != null && !transferAction.isRunning()", body)
        self.assertIn("aidAction != null && !aidAction.isRunning()", body)

    def test_threat_guard_still_preempts_field_aid(self):
        # A nearby threat still exits immediately, even with a finished
        # action pending: safety preempts the return-to-bag bookkeeping.
        threat = self.can_continue.index("threatNearbyGuard.test(ctx)")
        completion = self.can_continue.rindex("hasUnprocessedCompletion()")
        self.assertLess(threat, completion)


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Static contract tests for GuardCombatNode's return-to-post leaf.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: ``requestMoveTo`` cancels
the previous async path request and invalidates its callback, so reissuing
the guard return move unconditionally every tick livelocks the guard
whenever the native path callback takes more than one frame (600 frames,
distance unchanged, in transcription). The leaf must issue once on enter
and reissue only on anchor change or after a stall retry timeout, matching
SettlementBrainBuilder's return-to-settlement node.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NODE = (
    ROOT
    / "java-src/src/main/java/emberroutes/npc/combat/GuardCombatNode.java"
)


class GuardReturnMoveThrottleTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = NODE.read_text(encoding="utf-8")

    def test_no_unconditional_per_tick_issue(self):
        # Old shape: onTick called issueReturnMove(ctx) with no throttle state.
        self.assertNotIn("issueReturnMove(ctx);", self.src)
        self.assertIn("issueReturnMove(ctx, false);", self.src)

    def test_reissue_predicate_gates(self):
        self.assertIn("static boolean shouldReissueReturnMove(", self.src)
        self.assertIn("if (!hasIssued || anchorChanged) {", self.src)
        self.assertIn(
            "return !moving && !postureBlocking && simTime >= nextRetrySimTime;",
            self.src,
        )

    def test_issue_records_anchor_and_retry(self):
        self.assertIn("this.hasIssued = true;", self.src)
        self.assertIn("this.issuedAnchorX = anchor[0];", self.src)
        self.assertIn(
            "this.nextRetrySimTime = ctx.simTime + (entering ? 2.5 : 3.0);",
            self.src,
        )


if __name__ == "__main__":
    unittest.main()

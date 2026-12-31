#!/usr/bin/env python3
"""Static contract tests for queued-continuation draining on stand-up.

queueMoveAfterStandUp/queueFollowAfterStandUp (and the SIT/SLEEP queues)
write pendingKind first, then call commandStandUp, expecting the pending
continuation to fire when the NPC reaches STANDING. The pre-event
ENTERING_SEAT/ENTERING_BED branches (and APPROACHING_*) jump straight to
STANDING without passing through STANDING_UP, and beforeUpdate returns
early in STANDING, so without an explicit drain the queued move/follow/
sit/sleep is stranded forever (its reserved move seq never settles) until
some later sit/sleep cycle fires the stale continuation. Every path that
lands in STANDING from commandStandUp, plus finishStandUpClean (the
EXTERNAL_EXIT paths), must drain the pending continuation.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = (
    ROOT
    / "java-src/src/main/java/emberroutes/npc/NpcPostureController.java"
).read_text(encoding="utf-8")


def section(start_marker, end_marker):
    start = SRC.index(start_marker)
    return SRC[start : SRC.index(end_marker, start)]


class PosturePendingDrainTest(unittest.TestCase):
    def test_direct_standing_branches_drain_pending(self):
        body = section(
            "public boolean commandStandUp", "public void beforeUpdate"
        )
        # APPROACHING_*, pre-event ENTERING_SEAT, pre-event ENTERING_BED.
        self.assertEqual(body.count("state = PostureState.STANDING;"), 3)
        self.assertEqual(body.count("executePendingContinuation(npc);"), 3)
        for guard in (
            "if (!eventFired && !npc.isSittingOnFurniture())",
            "if (!eventFired && !npc.isOnBed() && !sleepInSitState)",
        ):
            branch = body[body.index(guard) : body.index(guard) + 300]
            self.assertIn("executePendingContinuation(npc);", branch)

    def test_finish_stand_up_clean_drains_pending(self):
        body = section(
            "private void finishStandUpClean",
            "public void forceImmediateReset",
        )
        self.assertIn("state = PostureState.STANDING;", body)
        self.assertIn("executePendingContinuation(npc);", body)
        # Drain only after reaching STANDING so SIT/SLEEP continuations
        # take the non-blocking path instead of re-queueing.
        self.assertLess(
            body.index("state = PostureState.STANDING;"),
            body.index("executePendingContinuation(npc);"),
        )

    def test_healthy_stand_up_path_still_drains(self):
        body = section(
            "private void tickStandingUp", "private void finishStandUpClean"
        )
        self.assertIn("executePendingContinuation(npc);", body)


if __name__ == "__main__":
    unittest.main()

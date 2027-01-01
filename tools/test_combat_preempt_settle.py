#!/usr/bin/env python3
"""Static contract tests for combat-preempt move settlement.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised:

- setCombatAimStrafe killed an in-flight trip (active=false) without
  settling its sequence: status stayed MOVING, settledSeq never advanced,
  and the Lua onArrival callback was delayed until combat-exit cleanup.
- Worse, collectSettledMoveEventLocked advanced its watermark but read
  the *current* status; a settle followed in the same tick by a new move
  (MOVING) or interrupt (IDLE) produced no event at all -- swallowed.
- Fix: preemption settles synchronously, every settle site writes a
  terminal snapshot via settleLocked, and collection reads the snapshot.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LOCO = ROOT / "java-src/src/main/java/emberroutes/npc/EmberLocomotionController.java"
MANAGER = ROOT / "java-src/src/main/java/emberroutes/npc/NpcManager.java"


def should_settle_on_preempt(active, move_seq, settled_seq):
    """Transcription of EmberLocomotionController.shouldSettleOnCombatPreempt."""
    return active and move_seq > settled_seq


def collect_old(status_after, settled, last_emitted):
    """Old collection: watermark advances, event only if current status terminal."""
    if settled > last_emitted:
        last_emitted = settled
        if status_after not in ("IDLE", "MOVING"):
            return status_after, last_emitted
    return None, last_emitted


def collect_new(snapshot_status, settled, last_emitted):
    """New collection: reads the settle snapshot, immune to later overwrites."""
    if settled > last_emitted:
        last_emitted = settled
        if snapshot_status not in ("IDLE", "MOVING"):
            return snapshot_status, last_emitted
    return None, last_emitted


class CombatPreemptSettleTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.loco = LOCO.read_text(encoding="utf-8")
        cls.manager = MANAGER.read_text(encoding="utf-8")

    def test_preempt_predicate_forms(self):
        self.assertTrue(should_settle_on_preempt(True, 6, 5))
        self.assertFalse(should_settle_on_preempt(True, 6, 6))   # already settled
        self.assertFalse(should_settle_on_preempt(False, 6, 5))  # queued, not ignited
        self.assertFalse(should_settle_on_preempt(False, 5, 5))  # no trip

    def test_snapshot_survives_same_tick_overwrite(self):
        # Settle INTERRUPTED, then a new move flips status to MOVING pre-collect.
        self.assertEqual(collect_old("MOVING", 5, 4), (None, 5))  # swallowed
        self.assertEqual(collect_new("INTERRUPTED", 5, 4), ("INTERRUPTED", 5))
        # Healthy path: terminal status still current at collect time.
        self.assertEqual(collect_new("ARRIVED", 5, 4), ("ARRIVED", 5))
        # No new settle: no event, watermark unchanged.
        self.assertEqual(collect_new("ARRIVED", 5, 5), (None, 5))

    def test_strafe_settles_and_all_sites_write_snapshot(self):
        self.assertIn('settleLocked(Status.INTERRUPTED, "COMBAT_PREEMPTED", moveSeq)', self.loco)
        # Definition + settleQueued + strafe + interrupt + latchArrived + failTrip.
        self.assertGreaterEqual(self.loco.count("settleLocked("), 6)
        self.assertIn("lastSettledStatus = terminal;", self.loco)

    def test_collection_reads_snapshot(self):
        self.assertIn("loco.getLastSettledStatus()", self.manager)
        self.assertIn("loco.getLastSettledReason()", self.manager)


if __name__ == "__main__":
    unittest.main()

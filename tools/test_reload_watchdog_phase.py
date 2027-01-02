#!/usr/bin/env python3
"""Static contract tests for reload watchdog phase dispatch.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised:

- completeFallbackOnWatchdog dispatched by ReloadKind, but one kind passes
  through several phases. LOAD_BULLETS in the rack phase re-ran
  handleLoadFinished, which judged done and restarted the rack phase with the
  timer zeroed: a 5.5s infinite loop that never racks. INSERT_MAG in the rack
  phase force-completed unchambered. RACK after rackBullet executed racked a
  second time, ejecting the live round just chambered.
- Fix: track Phase (UNLOAD/LOAD/RACK) in the start*Phase methods, dispatch the
  watchdog by phase, and make handleRackBullet idempotent via rackBulletDone.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RELOAD = ROOT / "java-src/src/main/java/emberroutes/npc/combat/NpcReloadAction.java"


def watchdog_action(phase, rack_done):
    """Transcription of NpcReloadAction.watchdogAction."""
    if phase is None:
        return "COMPLETE_ONLY"
    if phase == "UNLOAD":
        return "UNLOAD_FINISHED"
    if phase == "LOAD":
        return "LOAD_FINISHED"
    return "COMPLETE_ONLY" if rack_done else "RACK_THEN_COMPLETE"


class ReloadWatchdogPhaseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = RELOAD.read_text(encoding="utf-8")

    def test_dispatch_forms(self):
        self.assertEqual(watchdog_action("UNLOAD", False), "UNLOAD_FINISHED")
        self.assertEqual(watchdog_action("LOAD", False), "LOAD_FINISHED")  # healthy fallback
        self.assertEqual(watchdog_action("RACK", False), "RACK_THEN_COMPLETE")
        self.assertEqual(watchdog_action("RACK", True), "COMPLETE_ONLY")  # no second rack
        self.assertEqual(watchdog_action(None, False), "COMPLETE_ONLY")

    def test_phases_set_and_watchdog_uses_phase(self):
        self.assertIn("this.phase = Phase.RACK;", self.src)
        self.assertIn("this.phase = Phase.UNLOAD;", self.src)
        self.assertIn("this.phase = Phase.LOAD;", self.src)
        body = self.src.split("private void completeFallbackOnWatchdog()")[1].split("private void spawnEjectedRound")[0]
        self.assertIn("watchdogAction(phase, rackBulletDone)", body)
        self.assertNotIn("ReloadKind", body)

    def test_rack_bullet_idempotent(self):
        body = self.src.split("private void handleRackBullet()")[1].split("private void handleUnloadFinished")[0]
        self.assertIn("if (rackBulletDone)", body)
        self.assertIn("rackBulletDone = true;", body)


if __name__ == "__main__":
    unittest.main()

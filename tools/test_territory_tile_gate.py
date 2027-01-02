#!/usr/bin/env python3
"""Static contract tests for strict territory gating of furniture tiles.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised:

- trimOutsideRects is strict (any sub-tile outside the territory rects is
  deregistered, lease invalidated), but probeLoadedSiblingTiles never checked
  territory: scanning one inside tile re-registered every outside sibling, so
  a boundary-crossing bed/seat deactivated and revived inside the same sync,
  losing its lease each territory commit. Furniture spanning two settlements
  could also register in both, breaking lease single-occupancy.
- Fix: trimOutsideRects stores a deep copy of the rects per settlement and
  registerTileInternal gates every tile through tileWithinTerritory (same
  containsPoint as trim); never-synced settlements (direct registerTile in
  tests) stay ungated. Mask stays incomplete, so the slot stays inactive
  until the territory covers all tiles.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REG = ROOT / "java-src/src/main/java/emberroutes/warehouse/SmartObjectRegistry.java"


def contains(rects, x, y):
    return any(x >= r[0] and y >= r[1] and x < r[0] + r[2] and y < r[1] + r[3] for r in rects)


def tile_within(rects, x, y):
    """Transcription of SmartObjectRegistry.tileWithinTerritory."""
    return rects is None or contains(rects, x, y)


class TerritoryTileGateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = REG.read_text(encoding="utf-8")

    def test_gate_forms(self):
        rects = [(0, 0, 10, 10)]
        self.assertTrue(tile_within(None, 100, 100))       # unsynced: ungated
        self.assertTrue(tile_within(rects, 9, 5))          # inside tile of 2x1 bed
        self.assertFalse(tile_within(rects, 10, 5))        # outside sibling
        self.assertFalse(tile_within(rects, 5, 10))        # rotated 1x2 outside
        self.assertTrue(tile_within([(0, 0, 12, 12)], 10, 5))  # after expansion

    def test_trim_stores_rects_and_register_gates(self):
        trim = self.src.split("public static synchronized void trimOutsideRects")[1].split("public static String buildSlotId")[0]
        self.assertIn("ss.territoryRects = copy;", trim)
        self.assertIn("r.clone()", trim)
        reg = self.src.split("private static SmartSlot registerTileInternal")[1].split("public static synchronized SmartSlot onContainerScanned")[0]
        self.assertIn("tileWithinTerritory(ss.territoryRects, tileX, tileY)", reg)


if __name__ == "__main__":
    unittest.main()

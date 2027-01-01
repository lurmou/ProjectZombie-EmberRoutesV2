#!/usr/bin/env python3
"""Static contract tests for ContainerDirtyQueue smart-furniture dirty marking.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised:

- The dirty-square consumer (scanSquareInternal) maintains both the
  container index and SmartObjectRegistry bed/seat/workstation slots on
  the same square, but the producer only marked squares for objects with
  containers. Placing/removing a containerless bed/chair/workstation
  never rescanned the square (pure-furniture squares have no tracker
  patrol), so slots never registered / never detached.
- The producer predicate must therefore cover smart furniture, using the
  same classification the registry itself uses, while plain objects stay
  unmarked (health case preserving the original filter intent).
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
QUEUE = ROOT / "java-src/src/main/java/emberroutes/warehouse/ContainerDirtyQueue.java"
PATCH = ROOT / "java-src/src/main/java/emberroutes/Patch_ItemContainer.java"


def should_mark(has_container, smart_furniture):
    """Transcription of ContainerDirtyQueue.shouldMarkSquare."""
    return has_container or smart_furniture


class ContainerDirtySmartFurnitureTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.queue = QUEUE.read_text(encoding="utf-8")
        cls.patch = PATCH.read_text(encoding="utf-8")

    def test_predicate_forms(self):
        self.assertTrue(should_mark(True, False))    # crate with container
        self.assertTrue(should_mark(False, True))    # containerless bed/chair
        self.assertTrue(should_mark(True, True))     # stove with container
        self.assertFalse(should_mark(False, False))  # plain wall/floor

    def test_producer_covers_smart_furniture(self):
        self.assertIn("markSquareIfTracked", self.queue)
        for classifier in ("isBedObject", "isSittableFurniture", "isWorkstationObject"):
            self.assertIn(f"SmartObjectRegistry.{classifier}(obj)", self.queue)
        self.assertNotIn("markSquareIfHasContainer", self.queue)

    def test_all_furniture_hooks_use_tracked_predicate(self):
        # AddSpecialObject/AddTileObject/Remove/Delete/Erosion: five hooks.
        self.assertEqual(self.patch.count("markSquareIfTracked(sq, obj)"), 5)
        self.assertNotIn("markSquareIfHasContainer", self.patch)


if __name__ == "__main__":
    unittest.main()

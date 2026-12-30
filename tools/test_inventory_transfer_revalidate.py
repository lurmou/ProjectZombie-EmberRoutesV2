#!/usr/bin/env python3
"""Static contract tests for queued inventory-transfer revalidation.

CI has no Lua runtime, so these guard the source-level contract that the
equivalent-transcription verification exercised: executeImmediateTransfer
must re-run canTransferItem at perform time (and adopt the fresh source
container it returns) instead of trusting the queue-time check. Equipped
items wait behind an unequip action, so capacity, favourite, lock and
allowed-item state can all change between queueing and performing; two
queued items can also each fit alone yet overflow together. Trusting the
stale check lets the perform step move items the current state forbids.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PANEL = (
    ROOT
    / "Contents/mods/EmberRoutes/42/media/lua/client/EmberRoutes/UI"
    / "NpcInventoryPanel.lua"
)


class InventoryTransferRevalidateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = PANEL.read_text(encoding="utf-8")
        start = cls.src.index("local function executeImmediateTransfer(op)")
        end = cls.src.index("local function ensureQueuedTransferClass()")
        cls.body = cls.src[start:end]

    def test_perform_revalidates_with_can_transfer_item(self):
        self.assertIn("canTransferItem(", self.body)
        self.assertIn("op.recipientOwner or sourceOwner", self.body)
        self.assertIn("op.floorMode", self.body)

    def test_revalidation_happens_before_detach_and_move(self):
        self.assertLess(
            self.body.index("canTransferItem("),
            self.body.index("detachBeforeMove("),
        )
        self.assertLess(
            self.body.index("canTransferItem("),
            self.body.index("ISTransferAction:transferItem("),
        )

    def test_fresh_source_container_adopted(self):
        # Unequipping can relocate the item; the queue-time srcContainer
        # may no longer contain it, so the rechecked container must win.
        self.assertIn("srcContainer = freshSrcContainer", self.body)


if __name__ == "__main__":
    unittest.main()

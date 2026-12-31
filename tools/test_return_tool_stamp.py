#!/usr/bin/env python3
"""Static contract tests for borrowed-tool stamp clearing.

The ER_BorrowedFrom stamp is the only record that a borrowed tool must go
back to its source container. It may be cleared only when the tool was
actually deposited or the source storage is gone. Transient failures
(container full / item not allowed / private, chunk unloaded, transfer
finished empty, source square unreachable) must keep the stamp and retry
after a cooldown; clearing it there silently keeps the tool forever.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BRAIN = ROOT / "java-src/src/main/java/emberroutes/npc/brain"
ACTION = (BRAIN / "ReturnToolAction.java").read_text(encoding="utf-8")
BUILDER = (BRAIN / "SettlementBrainBuilder.java").read_text(encoding="utf-8")


class ReturnToolStampTest(unittest.TestCase):
    def test_deposit_result_distinguishes_transient_failure(self):
        for name in ("DEPOSITED", "SOURCE_GONE", "RETRY_LATER"):
            self.assertIn(name, ACTION)
        # Unloaded chunk is transient, not "source destroyed".
        self.assertIn("区块未加载是暂时状态", ACTION)
        # Storage object still present (full/private/disallowing) -> retry.
        self.assertIn("hasAnyEligibleStorageObject(sq)", ACTION)

    def test_direct_deposit_respects_item_allowed(self):
        start = ACTION.index("private static ItemContainer findTargetStorageContainer")
        self.assertIn("ic.isItemAllowed(item)", ACTION[start:])

    def test_node_never_clears_stamp_on_failure_paths(self):
        # Remaining clears in the node: malformed stamp on enter, and
        # items the transfer action actually transferred. Failure paths
        # (transfer empty / no destination / unreachable) defer instead.
        self.assertEqual(
            BUILDER.count("rawset(ReturnToolAction.MODDATA_BORROWED_FROM_KEY, null)"),
            2,
        )
        self.assertGreaterEqual(BUILDER.count("deferRetry(ctx)"), 3)
        self.assertIn("DepositResult.RETRY_LATER", BUILDER)

    def test_retry_cooldown_gates_reentry(self):
        start = BUILDER.index("private static final class ReturnToolNode")
        node = BUILDER[start:]
        self.assertIn("ctx.simTime >= retryAfterSim", node)
        self.assertIn("retryAfterSim = ctx.simTime + 30.0", node)


if __name__ == "__main__":
    unittest.main()

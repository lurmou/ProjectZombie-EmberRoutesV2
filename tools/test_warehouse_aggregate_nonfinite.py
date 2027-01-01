#!/usr/bin/env python3
"""Static contract tests for WarehouseFastIndex aggregate totals.

CI does not compile Java, so these guard the source-level contract that the
equivalent-transcription verification exercised: the incremental Aggregate
ledger used plain ``totalCapacity += c.capacity`` / ``-= c.capacity`` deltas.
A +Infinity capacity container (the engine's unlimited container, retained
as +Inf by SmartObjectRegistry) makes the total +Inf while present and
Inf - Inf = NaN forever after removal; NaN capacity/usedWeight poisons the
totals the same irreversible way. The ledger must count infinite
contributions separately from the finite sum, and capacity/usedWeight must
be sanitized at scan time with the same rules as SmartObjectRegistry.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
INDEX = (
    ROOT
    / "java-src/src/main/java/emberroutes/warehouse/WarehouseFastIndex.java"
)


class WarehouseAggregateNonFiniteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = INDEX.read_text(encoding="utf-8")

    def test_no_raw_delta_on_totals(self):
        # Old shape: non-finite values entered the running sum directly and
        # could never be subtracted back out.
        self.assertNotIn("totalCapacity -= c.capacity;", self.src)
        self.assertNotIn("totalCapacity += c.capacity;", self.src)
        self.assertNotIn("totalUsedWeight -= c.usedWeight;", self.src)
        self.assertNotIn("totalUsedWeight += c.usedWeight;", self.src)

    def test_infinite_contributions_counted_separately(self):
        self.assertIn("int infiniteCapacityCount;", self.src)
        self.assertIn("int infiniteUsedWeightCount;", self.src)
        self.assertIn("double totalCapacityValue()", self.src)
        self.assertIn("double totalUsedWeightValue()", self.src)
        # Snapshot reads the derived value, not the finite-sum field.
        self.assertIn("Double.valueOf(a.totalCapacityValue())", self.src)
        self.assertIn("Double.valueOf(a.totalUsedWeightValue())", self.src)

    def test_scan_sanitizes_capacity_and_used_weight(self):
        self.assertIn("static double sanitizeCapacity(double capacity)", self.src)
        self.assertIn(
            "static double sanitizeUsedWeight(double usedWeight, double capacity)",
            self.src,
        )
        self.assertIn(
            "double cap = sanitizeCapacity(ic.getCapacity());", self.src
        )
        self.assertIn(
            "double used = sanitizeUsedWeight(ic.getContentsWeight(), cap);",
            self.src,
        )


if __name__ == "__main__":
    unittest.main()

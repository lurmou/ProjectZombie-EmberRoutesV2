"""Static contract: only +Infinity is the unlimited carry sentinel.

Double.isInfinite is true for both infinities, so using it to detect the
unlimited sentinel turns a negative-infinity (broken) maxWeight into
unlimited carry. Non-finite item weights must also never be assigned,
even on the unlimited path.
"""

import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
PICKER = ROOT / "java-src/src/main/java/emberroutes/warehouse/SmartItemPicker.java"
LOGISTICS = (
    ROOT
    / "java-src/src/main/java/emberroutes/npc/brain/LogisticsWorkDutyProvider.java"
)


class CarryUnlimitedSentinelTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = PICKER.read_text(encoding="utf-8")
        cls.logistics = LOGISTICS.read_text(encoding="utf-8")

    def test_no_is_infinite_sentinel_check(self):
        self.assertNotIn("Double.isInfinite(maxWeight)", self.src)

    def test_positive_infinity_sentinel_only_in_helper(self):
        # The exact-match sentinel lives in isUnlimitedCarry alone; the plan
        # and budget paths call the helper instead of open-coding the check.
        self.assertEqual(
            self.src.count("maxWeight == Double.POSITIVE_INFINITY"), 1
        )
        self.assertIn("public static boolean isUnlimitedCarry(double maxWeight)", self.src)
        self.assertIn("if (isUnlimitedCarry(maxWeight))", self.src)
        self.assertIn("this.unlimited = isUnlimitedCarry(maxWeight);", self.src)

    def test_logistics_sentinel_checks_use_helper(self):
        # preferBags gates (x2), canFitMoreAfterPacking, planPackIntoEquippedBags
        # limit + early return, and the chained-tour preferBags upgrade.
        self.assertNotIn("Double.isInfinite", self.logistics)
        self.assertEqual(
            self.logistics.count("SmartItemPicker.isUnlimitedCarry("), 6
        )

    def test_non_finite_item_weights_rejected(self):
        # planCarryAssignments unlimited loop + CarryBudget canFit/tryAssign.
        self.assertIn("if (!Double.isFinite(itemWeights[i]))", self.src)
        self.assertEqual(self.src.count("if (!Double.isFinite(rawWeight))"), 2)


if __name__ == "__main__":
    unittest.main()

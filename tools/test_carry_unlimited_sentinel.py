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


class CarryUnlimitedSentinelTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = PICKER.read_text(encoding="utf-8")

    def test_no_is_infinite_sentinel_check(self):
        self.assertNotIn("Double.isInfinite(maxWeight)", self.src)

    def test_positive_infinity_sentinel_in_plan_and_budget(self):
        self.assertEqual(
            self.src.count("maxWeight == Double.POSITIVE_INFINITY"), 2
        )

    def test_non_finite_item_weights_rejected(self):
        # planCarryAssignments unlimited loop + CarryBudget canFit/tryAssign.
        self.assertIn("if (!Double.isFinite(itemWeights[i]))", self.src)
        self.assertEqual(self.src.count("if (!Double.isFinite(rawWeight))"), 2)


if __name__ == "__main__":
    unittest.main()

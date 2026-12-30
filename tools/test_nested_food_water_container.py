#!/usr/bin/env python3
"""Static contract tests for nested-container food/water validation.

findBestEdibleFood / findCleanWaterContainer search recursively into nested
bags and return the owning container in ItemLocation, but ItemContainer
.contains is direct-items only (BatchContainerTransferAction checks main and
each bag separately for exactly this reason). Guarding the found item with
npc.getInventory().contains(...) therefore rejects every food/water item
stored in a backpack: the needs check sees it, the action fails on start,
and the NPC never eats or drinks from its bag. The guard must use the
container the search actually found the item in, and re-check that same
container at consume time so an item moved away mid-action is not consumed.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BRAIN = ROOT / "java-src/src/main/java/emberroutes/npc/brain"


class NestedFoodWaterContainerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.eat = (BRAIN / "EatFoodAction.java").read_text(encoding="utf-8")
        cls.drink = (BRAIN / "DrinkWaterAction.java").read_text(encoding="utf-8")

    def test_eat_start_guard_uses_found_container(self):
        self.assertIn("loc.container().contains(food)", self.eat)
        self.assertNotIn("getInventory().contains(food)", self.eat)
        self.assertIn("this.activeFoodContainer = loc.container()", self.eat)

    def test_eat_consume_rechecks_found_container(self):
        # Both completion and partial-eat-on-interrupt must refuse an item
        # that left its container during the action.
        self.assertGreaterEqual(
            self.eat.count("activeFoodContainer.contains("), 2
        )

    def test_drink_start_guard_uses_found_container(self):
        self.assertIn("loc.container().contains(loc.item())", self.drink)
        self.assertNotIn("getInventory().contains(loc.item())", self.drink)
        self.assertIn("this.activeItemContainer = loc.container()", self.drink)

    def test_drink_step_rechecks_found_container_not_main(self):
        start = self.drink.index("private void updateDrinkStep")
        body = self.drink[start:]
        self.assertIn("activeItemContainer.contains(activeItem)", body)
        self.assertNotIn("getInventory().contains(activeItem)", body)


if __name__ == "__main__":
    unittest.main()

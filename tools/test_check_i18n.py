#!/usr/bin/env python3
"""Tests for check_i18n.find_bad_percent: every % form a translation value
can take. Since B42 42.20.2 a literal percent must be written %%; the only
other legal form is a %1..%9 placeholder."""
import unittest

from check_i18n import find_bad_percent


class FindBadPercentTest(unittest.TestCase):
    def test_healthy_forms_pass(self):
        for value in [
            "no percent at all",
            "血量 %1",
            "HP%1%% H%2%% F%3%%%4",  # IGUI_ER_Roster_VitalsFmt as shipped
            "100%%",
            "%%%1",  # %% escape followed by placeholder
            "%8 and %9",
            "%1 %1 repeated placeholder",
        ]:
            self.assertIsNone(find_bad_percent(value), value)

    def test_bare_percent_rejected(self):
        for value in ["提升50% 伤害", "50% more damage", "100%", "%", "%%%"]:
            self.assertIsNotNone(find_bad_percent(value), value)

    def test_invalid_placeholder_numbers_rejected(self):
        for value in ["冷却%0秒", "范围%10格", "%19"]:
            self.assertIsNotNone(find_bad_percent(value), value)

    def test_printf_leftovers_rejected(self):
        for value in ["概率%x", "值%1$s", "%2$d"]:
            self.assertIsNotNone(find_bad_percent(value), value)

    def test_reports_first_offender_position(self):
        bad = find_bad_percent("ok %1 then 50% off")
        self.assertIsNotNone(bad)
        self.assertEqual(bad[0], len("ok %1 then 50"))


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Tests for check_i18n.find_bad_percent: every % form a translation value
can take. Since B42 42.20.2 a literal percent must be written %%; the only
other legal form is a %1..%9 placeholder."""
import unittest

from check_i18n import find_bad_percent, has_bad_printf, placeholders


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


class EscapeAwareScanTest(unittest.TestCase):
    """%% is a literal percent: what follows it is plain text, not a
    placeholder or printf specifier."""

    def test_escaped_percent_is_not_a_placeholder(self):
        self.assertEqual(placeholders("进度 %%1"), set())
        self.assertEqual(placeholders("%%%%1"), set())
        self.assertEqual(placeholders("100%%"), set())

    def test_real_placeholders_still_counted(self):
        self.assertEqual(placeholders("血量 %1 饥饿 %2"), {"1", "2"})
        self.assertEqual(placeholders("%%%1"), {"1"})  # %% escape + %1
        self.assertEqual(placeholders("%1 %% %1"), {"1"})

    def test_escaped_printf_forms_pass(self):
        for value in ["字面 %%s", "字面 %%d", "字面 %%f", "字面 %%.2f", "100%%"]:
            self.assertFalse(has_bad_printf(value), value)

    def test_unescaped_printf_forms_rejected(self):
        for value in ["值 %s", "值 %d", "值 %f", "值 %.2f", "%% 后 %s"]:
            self.assertTrue(has_bad_printf(value), value)


if __name__ == "__main__":
    unittest.main()

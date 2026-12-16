import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import tail_pz_log


def distill(lines):
    with tempfile.TemporaryDirectory() as d:
        p = Path(d) / "console.txt"
        p.write_text("\n".join(lines) + "\n", encoding="utf-8")
        return tail_pz_log.distill_log(p, full=True)


def warn(sec, msg):
    return f"[17-12-26 01:00:{sec:02d}.000] WARN : General     f:0 at x> {msg}"


class TailPzLogTest(unittest.TestCase):
    def test_frequent_warning_not_hidden_by_singletons(self):
        lines = [warn(k, f"rare warning {chr(97 + k)}") for k in range(25)]
        lines += [warn(k % 60, f"path blocked at {1000 + k},{2000 + k}") for k in range(40)]
        out = distill(lines)
        self.assertIn("[x40] path blocked at 1000,2000", out)
        # Number-normalized dedupe: 25 rares + 1 frequent pattern.
        self.assertIn("Unique Warnings: 26", out)
        self.assertLess(out.index("path blocked"), out.index("rare warning"))

    def test_log_line_mentioning_exception_is_not_error(self):
        out = distill([
            "[17-12-26 01:02:00.000] LOG  : General     f:0 at x> [EmberRoutes] Exception handler installed, Error: none",
            warn(1, "recovered from Exception in loader"),
        ])
        self.assertIn("Unique Errors: 0", out)
        self.assertIn("Exception handler installed", out)  # milestone kept
        self.assertIn("[x1] recovered from Exception in loader", out)

    def test_bare_exception_and_error_level_still_errors(self):
        out = distill([
            "java.lang.NullPointerException: boom",
            "java.lang.OutOfMemoryError: Java heap space",
            "\tat zombie.Foo.bar(Foo.java:10)",
            "[17-12-26 01:03:00.000] ERROR: General     f:0 at x> attempted index: foo",
            "    Callframe at: Alpha.lua line #10",
        ])
        self.assertIn("Unique Errors: 3", out)
        self.assertIn("NullPointerException", out)
        self.assertIn("OutOfMemoryError", out)

    def test_same_first_line_different_stack_stays_separate(self):
        lines = []
        for fn in ("Alpha.lua", "Beta.lua"):
            lines.append("[17-12-26 01:03:00.000] ERROR: General     f:0 at x> attempted index: foo of non-table")
            lines.append(f"    Callframe at: {fn} line #10")
        out = distill(lines)
        self.assertIn("Unique Errors: 2", out)
        self.assertIn("Alpha.lua", out)
        self.assertIn("Beta.lua", out)

    def test_same_error_repeated_merges_despite_numbers(self):
        lines = []
        for k in range(3):
            lines.append(f"[17-12-26 01:03:0{k}.000] ERROR: General     f:{k} at x> attempted index: foo at {100 + k}")
            lines.append(f"    Callframe at: Alpha.lua line #{10 + k}")
        out = distill(lines)
        self.assertIn("Unique Errors: 1", out)
        self.assertIn("[x3]", out)

    def test_nav_zone_noise_still_excluded(self):
        out = distill(["111ERROR: not adding suspicious zone 1,2"])
        self.assertIn("Unique Errors: 0 (plus 1 Nav-zone noise)", out)

    def test_negative_tail_rejected(self):
        r = subprocess.run(
            [sys.executable, str(Path(__file__).parent / "tail_pz_log.py"), "--tail", "-1"],
            capture_output=True, text=True,
        )
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("--tail must be >= 0", r.stderr)


if __name__ == "__main__":
    unittest.main()

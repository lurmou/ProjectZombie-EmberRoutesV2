#!/usr/bin/env python3
"""Unit tests for stop_gate_hook dirty-path parsing and gate selection."""
import unittest

from stop_gate_hook import gates_for_paths, parse_porcelain_z


class ParsePorcelainZTest(unittest.TestCase):
    def test_modified_and_untracked(self):
        out = " M Contents/Foo.lua\0?? Contents/newmod/Bar.lua\0"
        self.assertEqual(
            parse_porcelain_z(out),
            ["Contents/Foo.lua", "Contents/newmod/Bar.lua"],
        )

    def test_rename_returns_both_sides(self):
        # -z rename: status entry carries destination, next field is source.
        out = "R  Contents/New.txt\0Contents/Old.lua\0 M README.md\0"
        self.assertEqual(
            parse_porcelain_z(out),
            ["Contents/New.txt", "Contents/Old.lua", "README.md"],
        )

    def test_copy_returns_both_sides(self):
        out = "C  Contents/Copy.java\0Contents/Orig.java\0"
        self.assertEqual(
            parse_porcelain_z(out),
            ["Contents/Copy.java", "Contents/Orig.java"],
        )

    def test_unquoted_special_names(self):
        # -z never quotes: spaces, arrows and non-ASCII stay literal.
        out = " M Contents/a -> b.lua\0?? Contents/翻译.json\0"
        self.assertEqual(
            parse_porcelain_z(out),
            ["Contents/a -> b.lua", "Contents/翻译.json"],
        )

    def test_empty_and_trailing_nul(self):
        self.assertEqual(parse_porcelain_z(""), [])
        self.assertEqual(parse_porcelain_z("\0"), [])


class GatesForPathsTest(unittest.TestCase):
    def test_checker_edit_runs_both_gates(self):
        for path in ("tools/check_i18n.py", "tools/check_arch.py",
                     "tools/stop_gate_hook.py"):
            self.assertEqual(gates_for_paths([path]), (True, True), path)

    def test_code_runs_both_gates(self):
        self.assertEqual(gates_for_paths(["Contents/Foo.lua"]), (True, True))
        self.assertEqual(gates_for_paths(["java-src/Foo.java"]), (True, True))
        self.assertEqual(gates_for_paths(["Contents/FOO.LUA"]), (True, True))

    def test_translate_json_runs_i18n_only(self):
        path = "Contents/mods/EmberRoutes/42/media/lua/shared/Translate/CN/UI.json"
        self.assertEqual(gates_for_paths([path]), (True, False))

    def test_renamed_away_lua_still_triggers(self):
        paths = parse_porcelain_z("R  Contents/New.txt\0Contents/Old.lua\0")
        self.assertEqual(gates_for_paths(paths), (True, True))

    def test_unrelated_paths_run_nothing(self):
        self.assertEqual(gates_for_paths(["README.md", "docs/x.md"]), (False, False))
        self.assertEqual(gates_for_paths([]), (False, False))


if __name__ == "__main__":
    unittest.main()

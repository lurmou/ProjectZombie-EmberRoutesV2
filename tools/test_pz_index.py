#!/usr/bin/env python3
"""Regression tests for pz_index.py query semantics (synthetic index DB).

Run: python -m unittest discover -s tools -p 'test_*.py'
"""
import argparse
import contextlib
import io
import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pz_index as pz  # noqa: E402


def make_db(classes, methods=(), calls=()):
    tmp = tempfile.NamedTemporaryFile(suffix=".sqlite", delete=False)
    tmp.close()
    conn = sqlite3.connect(tmp.name)
    conn.executescript(
        """
        CREATE TABLE classes (name TEXT PRIMARY KEY, super_name TEXT, interfaces TEXT, flags INTEGER);
        CREATE TABLE methods (class_name TEXT, method_name TEXT, desc TEXT, flags INTEGER);
        CREATE TABLE calls (caller_class TEXT, caller_method TEXT, caller_desc TEXT,
                            opcode TEXT, callee_owner TEXT, callee_name TEXT, callee_desc TEXT);
        """
    )
    conn.executemany("INSERT INTO classes VALUES (?, ?, '', 1)", classes)
    conn.executemany("INSERT INTO methods VALUES (?, ?, ?, 1)", methods)
    conn.executemany("INSERT INTO calls VALUES (?, ?, '()V', 'INVOKEVIRTUAL', ?, ?, ?)", calls)
    conn.commit()
    conn.close()
    return tmp.name


class ResolveClassTest(unittest.TestCase):
    def setUp(self):
        self.db = make_db([
            ("zombie/a/Patch_ItemContainer", "java/lang/Object"),
            ("zombie/b/PatchXItemContainer", "java/lang/Object"),
            ("zombie/d/IsoZombie", "java/lang/Object"),
        ])
        self.conn = pz.connect_ro(Path(self.db))

    def test_underscore_matches_literally_not_any_char(self):
        # '_' is LIKE's single-char wildcard: without escaping this was
        # reported ambiguous against PatchXItemContainer.
        self.assertEqual(
            pz.resolve_class(self.conn, "Patch_ItemContainer"),
            "zombie/a/Patch_ItemContainer",
        )

    def test_underscore_does_not_resolve_to_wrong_class(self):
        db = make_db([("zombie/b/PatchXItemContainer", "java/lang/Object")])
        conn = pz.connect_ro(Path(db))
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit):
                pz.resolve_class(conn, "Patch_ItemContainer")

    def test_percent_is_not_a_wildcard(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit):
                pz.resolve_class(self.conn, "Iso%")
            with self.assertRaises(SystemExit):
                pz.resolve_class(self.conn, "%Zombie")

    def test_exact_and_unique_suffix_still_resolve(self):
        self.assertEqual(pz.resolve_class(self.conn, "zombie.d.IsoZombie"), "zombie/d/IsoZombie")
        self.assertEqual(pz.resolve_class(self.conn, "IsoZombie"), "zombie/d/IsoZombie")


class InnerClassResolveTest(unittest.TestCase):
    """Nested classes are stored under JVM internal names (Outer$Inner);
    the source spelling Outer.Inner and bare simple names must resolve."""

    def setUp(self):
        self.db = make_db([
            ("zombie/a/Outer$Inner", "java/lang/Object"),
            ("zombie/b/Other$Inner", "java/lang/Object"),
            ("zombie/c/Unique$Only", "java/lang/Object"),
            ("zombie/e/Top$Mid$Deep", "java/lang/Object"),
            ("zombie/f/Outer$Patch_Item", "java/lang/Object"),
            ("zombie/g/MyInner", "java/lang/Object"),
        ])
        self.conn = pz.connect_ro(Path(self.db))

    def test_dotted_nested_forms_resolve(self):
        self.assertEqual(pz.resolve_class(self.conn, "zombie.a.Outer.Inner"),
                         "zombie/a/Outer$Inner")
        self.assertEqual(pz.resolve_class(self.conn, "Unique.Only"),
                         "zombie/c/Unique$Only")
        self.assertEqual(pz.resolve_class(self.conn, "Top.Mid.Deep"),
                         "zombie/e/Top$Mid$Deep")
        self.assertEqual(pz.resolve_class(self.conn, "Mid.Deep"),
                         "zombie/e/Top$Mid$Deep")

    def test_bare_nested_simple_name_resolves_when_unique(self):
        self.assertEqual(pz.resolve_class(self.conn, "Only"), "zombie/c/Unique$Only")
        self.assertEqual(pz.resolve_class(self.conn, "Deep"), "zombie/e/Top$Mid$Deep")

    def test_underscore_in_nested_name_stays_literal(self):
        self.assertEqual(pz.resolve_class(self.conn, "Outer.Patch_Item"),
                         "zombie/f/Outer$Patch_Item")

    def test_ambiguous_nested_simple_name_lists_matches(self):
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            with self.assertRaises(SystemExit):
                pz.resolve_class(self.conn, "Inner")
        self.assertIn("Ambiguous", err.getvalue())
        self.assertIn("zombie/a/Outer$Inner", err.getvalue())
        self.assertIn("zombie/b/Other$Inner", err.getvalue())
        # Segment boundary: MyInner is not a match for Inner.
        self.assertNotIn("MyInner", err.getvalue())

    def test_internal_name_spelling_still_exact(self):
        self.assertEqual(pz.resolve_class(self.conn, "zombie/c/Unique$Only"),
                         "zombie/c/Unique$Only")
        self.assertEqual(pz.resolve_class(self.conn, "Unique$Only"),
                         "zombie/c/Unique$Only")

    def test_dotted_query_ambiguous_between_package_and_nested(self):
        db = make_db([
            ("zombie/a/Outer/Inner", "java/lang/Object"),
            ("zombie/a/Outer$Inner", "java/lang/Object"),
        ])
        conn = pz.connect_ro(Path(db))
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit):
                pz.resolve_class(conn, "zombie.a.Outer.Inner")
        # The slash spelling is an internal name and stays unambiguous.
        self.assertEqual(pz.resolve_class(conn, "zombie/a/Outer/Inner"),
                         "zombie/a/Outer/Inner")
        self.assertEqual(pz.resolve_class(conn, "zombie/a/Outer$Inner"),
                         "zombie/a/Outer$Inner")

    def test_empty_query_rejected_not_crash(self):
        for raw in ("", ".", "/"):
            with contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit):
                    pz.resolve_class(self.conn, raw)


class FilterWildcardTest(unittest.TestCase):
    def setUp(self):
        self.db = make_db(
            [("zombie/d/IsoZombie", "java/lang/Object")],
            methods=[
                ("zombie/d/IsoZombie", "get_Item", "()V"),
                ("zombie/d/IsoZombie", "getXItem", "()V"),
            ],
            calls=[
                ("zombie/a/A", "m", "zombie/d/IsoZombie", "hit", "(Lzombie/Patch_Item;)V"),
                ("zombie/a/B", "m", "zombie/d/IsoZombie", "hit", "(Lzombie/PatchXItem;)V"),
            ],
        )

    def run_cmd(self, func, **kwargs):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            func(argparse.Namespace(db=self.db, **kwargs))
        return out.getvalue()

    def test_callers_desc_underscore_literal(self):
        out = self.run_cmd(pz.cmd_callers, cls="IsoZombie", method="hit",
                           desc="Patch_Item", limit=200)
        self.assertIn("zombie/a/A", out)
        self.assertNotIn("zombie/a/B", out)

    def test_methods_like_underscore_literal(self):
        out = self.run_cmd(pz.cmd_methods, cls="IsoZombie", like="get_Item", limit=200)
        self.assertIn("get_Item", out)
        self.assertNotIn("getXItem", out)

    def test_callees_filter_underscore_literal(self):
        db = make_db(
            [("zombie/d/IsoZombie", "java/lang/Object")],
            calls=[
                ("zombie/d/IsoZombie", "m", "zombie/Patch_Item", "x", "()V"),
                ("zombie/d/IsoZombie", "m", "zombie/PatchXItem", "x", "()V"),
            ],
        )
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            pz.cmd_callees(argparse.Namespace(
                db=db, cls="IsoZombie", method="m", filter="zombie/Patch_Item", limit=250))
        self.assertIn("zombie/Patch_Item", out.getvalue())
        self.assertNotIn("PatchXItem", out.getvalue())


class LimitAndRecursionTest(unittest.TestCase):
    def test_negative_limit_rejected(self):
        # SQLite LIMIT -1 means "no limit"; the CLI must not pass it through.
        with self.assertRaises(argparse.ArgumentTypeError):
            pz.nonnegative_int("-1")
        self.assertEqual(pz.nonnegative_int("0"), 0)
        self.assertEqual(pz.nonnegative_int("200"), 200)

    def test_sql_fetches_bounded_and_reports_truncation(self):
        db = make_db([(f"zombie/c{i}", "java/lang/Object") for i in range(5)])
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            pz.cmd_sql(argparse.Namespace(
                db=db, query="SELECT name FROM classes ORDER BY name", limit=2))
        text = out.getvalue()
        self.assertIn("zombie/c0", text)
        self.assertIn("zombie/c1", text)
        self.assertNotIn("zombie/c2", text)
        self.assertIn("truncated to 2", text)

    def test_subclasses_terminates_on_hierarchy_cycle(self):
        db = make_db([
            ("zombie/x/A", "zombie/x/B"),
            ("zombie/x/B", "zombie/x/A"),
            ("zombie/x/C", "zombie/x/B"),
        ])
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            pz.cmd_subclasses(argparse.Namespace(db=db, cls="zombie/x/A", methods=""))
        text = out.getvalue()
        self.assertIn("zombie/x/B", text)
        self.assertIn("zombie/x/C", text)
        self.assertNotIn("depth=3", text)


if __name__ == "__main__":
    unittest.main()

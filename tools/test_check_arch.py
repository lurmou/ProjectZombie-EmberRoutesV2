#!/usr/bin/env python3
"""Tests for check_arch access-form completeness.

Lua spellings are interchangeable (5.1 manual: a.name is sugar for
a["name"], v:name(...) for v.name(v, ...), literal keys/module names may
be split with ..), and a global may be aliased in the same file. Each
architecture rule must recognise every literal form, or the bracketed
spelling silently bypasses the gate; healthy forms (comments, strings,
longer identifiers, scoped resets, non-hot events) must stay clean.
"""
import unittest

from check_arch import (
    bypass_hot_event,
    calls_member,
    compat_leak,
    disable_menu_write,
    events_add_call,
    java_public_static_methods,
    member_refs,
    scan_lua,
    strip_java_comments_and_strings,
    unknown_module_keys,
)


def lua(src):
    clean, reqs, literals = scan_lua(src)
    return clean, reqs, literals


class RequireFormsTest(unittest.TestCase):
    def test_every_literal_form_is_recovered(self):
        for src in [
            'local m = require "EmberRoutes/UI/Foo"',
            "local m = require('EmberRoutes/UI/Foo')",
            'local m = require(("EmberRoutes/UI/Foo"))',
            'local m = require("Ember" .. "Routes/UI/Foo")',
            'local m = require[[EmberRoutes/UI/Foo]]',
            'local r = require\nlocal m = r("EmberRoutes/UI/Foo")',
            'local r = require\nlocal m = r "EmberRoutes/UI/Foo"',
        ]:
            self.assertEqual(lua(src)[1], ["EmberRoutes/UI/Foo"], src)

    def test_healthy_forms(self):
        # Concatenating the require *result* does not extend the name.
        self.assertEqual(
            lua('local s = require("EmberRoutes/UI/Foo") .. "x"')[1],
            ["EmberRoutes/UI/Foo"],
        )
        # A required module table is not a require alias.
        self.assertEqual(
            lua('local m = require("EmberRoutes/UI/Foo")\nm.bar("EmberRoutes/UI/Baz")')[1],
            ["EmberRoutes/UI/Foo"],
        )
        self.assertEqual(lua('-- require "EmberRoutes/UI/Foo"')[1], [])


class MemberFormsTest(unittest.TestCase):
    def refs(self, src):
        clean, _, literals = lua(src)
        return member_refs(clean, literals, "EmberRoutesJava")

    def test_every_literal_form_is_recovered(self):
        for src in [
            "EmberRoutesJava.noSuch()",
            "EmberRoutesJava:noSuch()",
            'EmberRoutesJava["noSuch"]()',
            'EmberRoutesJava["no" .. "Such"]()',
            "local b = EmberRoutesJava\nb.noSuch()",
            "local b = EmberRoutesJava\nb:noSuch()",
            'local b = EmberRoutesJava\nb["noSuch"]()',
        ]:
            self.assertEqual(self.refs(src), ["noSuch"], src)

    def test_global_reset_every_form(self):
        for src in [
            "EmberRoutesJava.reset()",
            "EmberRoutesJava:reset()",
            'EmberRoutesJava["reset"]()',
            'EmberRoutesJava["re" .. "set"]()',
            "local b = EmberRoutesJava\nb.reset()",
        ]:
            clean, _, literals = lua(src)
            self.assertTrue(
                calls_member(clean, literals, "EmberRoutesJava", "reset"), src
            )

    def test_scoped_reset_is_healthy(self):
        clean, _, literals = lua("EmberRoutesJava.resetWarehouse()")
        self.assertFalse(calls_member(clean, literals, "EmberRoutesJava", "reset"))


class EventsFormsTest(unittest.TestCase):
    def test_add_every_form(self):
        for src in [
            "Events.OnTick.Add(fn)",
            'Events["OnTick"].Add(fn)',
            'Events.OnTick["Add"](fn)',
            'Events["On" .. "Tick"]["A" .. "dd"](fn)',
            "local E = Events\nE.OnTick.Add(fn)",
        ]:
            clean, _, literals = lua(src)
            self.assertTrue(events_add_call(clean, literals), src)

    def test_healthy_forms(self):
        for src in [
            "Events.OnTick.Remove(fn)",
            "-- Events.OnTick.Add(fn)",
            'local s = "Events.OnTick.Add(fn)"',
        ]:
            clean, _, literals = lua(src)
            self.assertFalse(events_add_call(clean, literals), src)

    def test_hot_event_bypass_forms(self):
        for src in [
            "scope:on(Events.OnTick, fn)",
            'scope:on(Events["LoadGridsquare"], fn)',
            "local E = Events\nscope:on(E.ReuseGridsquare, fn)",
        ]:
            clean, _, literals = lua(src)
            self.assertTrue(bypass_hot_event(clean, literals), src)
        clean, _, literals = lua("scope:on(Events.OnPlayerUpdate, fn)")
        self.assertFalse(bypass_hot_event(clean, literals))


class FlagAndCompatFormsTest(unittest.TestCase):
    def test_disable_menu_write_forms(self):
        for src in [
            "menu.disableWorldMenu = false",
            'menu["disableWorldMenu"] = false',
            'menu["disable" .. "WorldMenu"] = false',
        ]:
            clean, _, literals = lua(src)
            self.assertTrue(disable_menu_write(clean, literals), src)
        clean, _, literals = lua("if menu.disableWorldMenu == false then end")
        self.assertFalse(disable_menu_write(clean, literals))

    def test_compat_leak_forms_and_healthy(self):
        for src in [
            "local mods = getActivatedMods()",
            'local mods = _G["getActivatedMods"]()',
            'local mods = _G["get" .. "ActivatedMods"]()',
        ]:
            clean, _, literals = lua(src)
            self.assertTrue(compat_leak(clean, literals), src)
        for src in [
            "local getActivatedModsCached = 1",
            'local s = "getActivatedMods"',
        ]:
            clean, _, literals = lua(src)
            self.assertFalse(compat_leak(clean, literals), src)


class JavaMethodFormsTest(unittest.TestCase):
    def methods(self, decl):
        return java_public_static_methods(strip_java_comments_and_strings(decl))

    def test_modifier_orders_and_annotations(self):
        for decl in [
            "public static void foo() {}",
            "public static synchronized void foo() {}",
            "public static @Deprecated void foo() {}",
            "static public final void foo() {}",
            "public final static String[] foo() {}",
            "@Deprecated public static void foo() {}",
            "public static <T> T foo() {}",
            "public static native void foo();",
        ]:
            self.assertEqual(self.methods(decl), {"foo"}, decl)

    def test_non_bridge_declarations_excluded(self):
        for decl in [
            "private static void foo() {}",
            "public void foo() {}",
            "public static final int FOO = 1;",
            "public static class Inner {}",
            "// public static void foo() {}",
        ]:
            self.assertEqual(self.methods(decl), set(), decl)


class ModuleLifecycleKeyTest(unittest.TestCase):
    def unknown(self, src):
        clean, _, literals = lua(src)
        return unknown_module_keys(clean, literals)

    def test_misspelled_hook_every_form(self):
        for src in [
            'Kernel.registerModule({ id = "s", onInitModData = function() end })',
            'Kernel.registerModule({ id = "s", ["onInitModData"] = function() end })',
            'Kernel.registerModule({ id = "s", ["onInit" .. "ModData"] = f })',
            'Kernel["registerModule"]({ id = "s", onInitModData = f })',
            'local K = Kernel\nK.registerModule({ id = "s", onWorldRedy = f })',
            'Kernel.registerModule({ id = "s"; onTeardwon = f })',
        ]:
            self.assertEqual(len(self.unknown(src)), 1, src)

    def test_healthy_forms(self):
        for src in [
            # Every key Kernel actually dispatches.
            'Kernel.registerModule({ id = "s", onModDataReady = f,'
            " onWorldReady = f, onPlayerCreated = f, onTickPaused = f,"
            " onTeardown = f, tick = t, ticks = ts })",
            # Nested tick spec keys are not module keys.
            'Kernel.registerModule({ id = "s",'
            ' tick = { stage = "MACRO_WORLD", fn = f } })',
            # Assignments and tables inside hook bodies are not keys.
            'Kernel.registerModule({ id = "s", onWorldReady = function(scope)'
            " local x = 1, y = 2"
            " if x then y = { onInitModData = 1 } end"
            " for i = 1, 2 do x = i end"
            " while x do x = nil end"
            " repeat x = 1 until x"
            " do local z = 3 end"
            " end })",
            # Another registry with its own schema is not Kernel's.
            'Theme.registerModule({ id = "er.x", labelKey = "k", label = "X" })',
            # Comment/string mentions are not registrations.
            '-- Kernel.registerModule({ onInitModData = f })',
            'local s = "Kernel.registerModule({ onInitModData = f })"',
        ]:
            self.assertEqual(self.unknown(src), [], src)


if __name__ == "__main__":
    unittest.main()

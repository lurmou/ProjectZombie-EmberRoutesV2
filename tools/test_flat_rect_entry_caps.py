#!/usr/bin/env python3
"""Static contract tests for Java flat-rect entry caps.

Lua SettlementStore.toFlatRects filters per-rect validity but does not cap
the count, and the save-repair path does not enforce commit's MAX_AREAS
gate. syncToJava truncates before syncSettlementAreas, but
inspectAreasEnclosure (per-tile loop) and syncEditorState (normalize +
outline + fill) received the uncapped list, so a damaged save with
thousands of valid-side areas could hang the panel/editor. Every Java
flat-rect entry must bound both rect count and side length, matching
Lua Geometry MAX_AREAS/MAX_SIDE (preview gets a wider but finite cap).
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MAIN = ROOT / "java-src/src/main/java/emberroutes"


def read(rel):
    return (MAIN / rel).read_text(encoding="utf-8")


class FlatRectEntryCapsTest(unittest.TestCase):
    def test_inspect_and_sync_cap_territory_rects(self):
        bridge = read("EmberRoutesBridge.java")
        self.assertIn("Math.min(len, TerritoryContour.MAX_TERRITORY_RECTS * 4)", bridge)
        self.assertIn("TerritoryContour.isRawRectWithinLimits(rw, rh)", bridge)
        index = read("warehouse/WarehouseFastIndex.java")
        self.assertIn(
            "Math.min(len, TerritoryContour.MAX_TERRITORY_RECTS * 4)", index
        )
        self.assertIn("TerritoryContour.isRawRectWithinLimits(rw, rh)", index)

    def test_editor_preview_cap_is_wider_but_bounded(self):
        renderer = read("warehouse/TerritoryRenderer.java")
        self.assertIn("Math.min(len, TerritoryContour.MAX_PREVIEW_RECTS * 4)", renderer)
        self.assertIn("TerritoryContour.isRawRectWithinLimits(rw, rh)", renderer)

    def test_no_uncapped_flat_rect_loop_remains(self):
        for rel in (
            "EmberRoutesBridge.java",
            "warehouse/WarehouseFastIndex.java",
            "warehouse/TerritoryRenderer.java",
        ):
            src = read(rel)
            self.assertNotIn("if (rw > 0 && rh > 0)", src, rel)


if __name__ == "__main__":
    unittest.main()

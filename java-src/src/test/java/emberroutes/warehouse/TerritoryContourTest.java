package emberroutes.warehouse;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 领地填充 Quad 的无 T 型接缝不变式。
 *
 * <p>回归背景：buildSeamlessFillQuads 旧实现在规约矩形超过 24 个时直接返回
 * 规约矩形本身，长边中点落入相邻小矩形的顶点即 T 型接缝，与类文档
 * 「无 T 型顶点裂缝」保证矛盾；领地上限 128 个区域（SettlementGeometry
 * MAX_AREAS）时很容易超过 24。同一形状在 24 个以内走坐标压缩基本格则无此问题。
 */
class TerritoryContourTest {

    private static List<int[]> rects(int[]... rs) {
        return new ArrayList<>(List.of(rs));
    }

    /** 覆盖的单位格集合（x,y 打包）。 */
    private static Set<Long> cellsOfQuads(int[] quads) {
        Set<Long> cells = new HashSet<>();
        for (int i = 0; i + 3 < quads.length; i += 4) {
            for (int x = quads[i]; x < quads[i + 2]; x++) {
                for (int y = quads[i + 1]; y < quads[i + 3]; y++) {
                    assertTrue(cells.add(((long) x << 32) | (y & 0xffffffffL)),
                            "quads must not overlap");
                }
            }
        }
        return cells;
    }

    private static Set<Long> cellsOfRects(List<int[]> rs) {
        Set<Long> cells = new HashSet<>();
        for (int[] r : rs) {
            if (r[2] <= 0 || r[3] <= 0) continue;
            for (int x = r[0]; x < r[0] + r[2]; x++) {
                for (int y = r[1]; y < r[1] + r[3]; y++) {
                    cells.add(((long) x << 32) | (y & 0xffffffffL));
                }
            }
        }
        return cells;
    }

    /** 任一 Quad 的顶点不得落在另一 Quad 边的内部（T 型接缝）。 */
    private static void assertNoTJunctions(int[] quads) {
        Set<Long> verts = new HashSet<>();
        for (int i = 0; i + 3 < quads.length; i += 4) {
            verts.add(((long) quads[i] << 32) | (quads[i + 1] & 0xffffffffL));
            verts.add(((long) quads[i] << 32) | (quads[i + 3] & 0xffffffffL));
            verts.add(((long) quads[i + 2] << 32) | (quads[i + 1] & 0xffffffffL));
            verts.add(((long) quads[i + 2] << 32) | (quads[i + 3] & 0xffffffffL));
        }
        for (int i = 0; i + 3 < quads.length; i += 4) {
            int x1 = quads[i], y1 = quads[i + 1], x2 = quads[i + 2], y2 = quads[i + 3];
            for (long v : verts) {
                int vx = (int) (v >> 32);
                int vy = (int) v;
                assertFalse((vy == y1 || vy == y2) && x1 < vx && vx < x2,
                        "T-junction at (" + vx + "," + vy + ") on horizontal edge");
                assertFalse((vx == x1 || vx == x2) && y1 < vy && vy < y2,
                        "T-junction at (" + vx + "," + vy + ") on vertical edge");
            }
        }
    }

    private static void assertFillExactAndSeamless(List<int[]> raw) {
        int[] quads = TerritoryContour.buildSeamlessFillQuads(raw);
        assertEquals(cellsOfRects(raw), cellsOfQuads(quads), "fill must cover exactly the union");
        assertNoTJunctions(quads);
    }

    @Test
    void tJunctionShapeWithinOldLimitStaysSeamless() {
        // 健康对照：长条 + 贴边小块，旧实现 ≤24 时已无 T 型接缝
        assertFillExactAndSeamless(rects(new int[]{0, 0, 10, 2}, new int[]{2, 2, 3, 2}));
    }

    @Test
    void tJunctionShapeBeyondOldLimitStaysSeamless() {
        // 回归：同一形状加 30 个孤立小块使规约矩形达 32 个，旧实现回退为规约矩形，
        // (2,2)/(5,2) 落在长条上边内部形成 T 型接缝
        List<int[]> raw = rects(new int[]{0, 0, 10, 2}, new int[]{2, 2, 3, 2});
        for (int i = 0; i < 30; i++) {
            raw.add(new int[]{20 + i * 3, 20, 1, 1});
        }
        assertTrue(TerritoryContour.normalizeDisjoint(raw).size() > 24);
        assertFillExactAndSeamless(raw);
    }

    @Test
    void donutAndOverlapAndInvalidForms() {
        // 回字形内院
        assertFillExactAndSeamless(rects(
                new int[]{0, 0, 6, 2}, new int[]{0, 4, 6, 2},
                new int[]{0, 2, 2, 2}, new int[]{4, 2, 2, 2}));
        // 重叠输入先规约
        assertFillExactAndSeamless(rects(new int[]{0, 0, 5, 5}, new int[]{3, 3, 5, 5}));
        // 负坐标
        assertFillExactAndSeamless(rects(new int[]{-4, -3, 6, 2}, new int[]{-2, -1, 2, 4}));
        // 空 / 全无效
        assertEquals(0, TerritoryContour.buildSeamlessFillQuads(List.of()).length);
        assertEquals(0, TerritoryContour.buildSeamlessFillQuads(
                rects(new int[]{0, 0, 0, 3}, new int[]{1, 1, 2, -1})).length);
        // 单矩形原样
        assertArrayEquals(new int[]{1, 2, 4, 6},
                TerritoryContour.buildSeamlessFillQuads(rects(new int[]{1, 2, 3, 4})));
    }

    @Test
    void manyStripsStaySeamless() {
        // 64 条错位竖条 + 底部横条：规约后远超 24，基本格分解仍须无缝且覆盖精确
        List<int[]> raw = new ArrayList<>();
        raw.add(new int[]{0, 0, 128, 1});
        for (int i = 0; i < 64; i++) {
            raw.add(new int[]{i * 2, 1, 1, 1 + (i % 7)});
        }
        assertFillExactAndSeamless(raw);
    }

    @Test
    void rawRectLimitsMatchLuaGeometryCaps() {
        // 健康形态：合法边长（含上限本身）通过
        assertTrue(TerritoryContour.isRawRectWithinLimits(1, 1));
        assertTrue(TerritoryContour.isRawRectWithinLimits(128, 128));
        assertTrue(TerritoryContour.isRawRectWithinLimits(128, 1));
        // 坏形态：超上限边长、零、负数一律拒绝（与 Lua Geometry.valid 同口径）
        assertFalse(TerritoryContour.isRawRectWithinLimits(129, 1));
        assertFalse(TerritoryContour.isRawRectWithinLimits(1, 129));
        assertFalse(TerritoryContour.isRawRectWithinLimits(100000, 100000));
        assertFalse(TerritoryContour.isRawRectWithinLimits(0, 5));
        assertFalse(TerritoryContour.isRawRectWithinLimits(5, 0));
        assertFalse(TerritoryContour.isRawRectWithinLimits(-3, 5));
        assertFalse(TerritoryContour.isRawRectWithinLimits(5, -3));
        // 数量上限与 Lua MAX_AREAS 同口径；预览上限更宽但仍有界
        assertEquals(128, TerritoryContour.MAX_TERRITORY_RECTS);
        assertEquals(128, TerritoryContour.MAX_RECT_SIDE);
        assertTrue(TerritoryContour.MAX_PREVIEW_RECTS > TerritoryContour.MAX_TERRITORY_RECTS);
    }
}

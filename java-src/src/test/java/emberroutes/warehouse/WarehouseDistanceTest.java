package emberroutes.warehouse;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WarehouseDistanceTest {
    private static final List<int[]> RECTS = List.of(
            new int[]{100, 100, 10, 10},
            new int[]{200, 100, 10, 10});

    @Test
    void finitePointsKeepExactDistances() {
        // 健康对照：领地内、边上、轴向外、角外、多矩形取最近
        assertEquals(0.0, WarehouseFastIndex.distanceToRects2D(RECTS, 105, 105));
        assertEquals(0.0, WarehouseFastIndex.distanceToRects2D(RECTS, 100, 105));
        assertEquals(0.0, WarehouseFastIndex.distanceToRects2D(RECTS, 110, 110));
        assertEquals(10.0, WarehouseFastIndex.distanceToRects2D(RECTS, 90, 105));
        assertEquals(5.0, WarehouseFastIndex.distanceToRects2D(RECTS, 105, 115));
        assertEquals(5.0, WarehouseFastIndex.distanceToRects2D(RECTS, 97, 96));
        assertEquals(45.0, WarehouseFastIndex.distanceToRects2D(RECTS, 155, 105));
        assertEquals(0.0, WarehouseFastIndex.distanceToRects2D(RECTS, 205, 105));
    }

    @Test
    void nonFinitePointsAreUnknownNotInside() {
        // NaN 旧口径：比较全为假，轴被当作落在矩形内，距离读成 0 或有限值
        assertEquals(Double.MAX_VALUE,
                WarehouseFastIndex.distanceToRects2D(RECTS, Double.NaN, 105));
        assertEquals(Double.MAX_VALUE,
                WarehouseFastIndex.distanceToRects2D(RECTS, 105, Double.NaN));
        assertEquals(Double.MAX_VALUE,
                WarehouseFastIndex.distanceToRects2D(RECTS, Double.NaN, Double.NaN));
        assertEquals(Double.MAX_VALUE,
                WarehouseFastIndex.distanceToRects2D(RECTS, Double.NaN, 0));
        assertEquals(Double.MAX_VALUE,
                WarehouseFastIndex.distanceToRects2D(RECTS, Double.POSITIVE_INFINITY, 105));
        assertEquals(Double.MAX_VALUE,
                WarehouseFastIndex.distanceToRects2D(RECTS, 105, Double.NEGATIVE_INFINITY));
    }

    @Test
    void malformedRectsAreSkipped() {
        assertEquals(Double.MAX_VALUE, WarehouseFastIndex.distanceToRects2D(null, 105, 105));
        assertEquals(Double.MAX_VALUE, WarehouseFastIndex.distanceToRects2D(List.of(), 105, 105));
        assertEquals(Double.MAX_VALUE, WarehouseFastIndex.distanceToRects2D(
                Arrays.asList(null, new int[]{1, 2}, new int[]{100, 100, 0, 10},
                        new int[]{100, 100, 10, -1}), 105, 105));
        // 畸形条目不遮蔽有效矩形
        assertEquals(0.0, WarehouseFastIndex.distanceToRects2D(
                Arrays.asList(null, new int[]{100, 100, 10, 10}), 105, 105));
    }
}

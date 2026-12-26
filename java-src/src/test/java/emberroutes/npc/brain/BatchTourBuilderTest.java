package emberroutes.npc.brain;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 巡回计划租约覆盖判定：任一源箱/目标箱租约失败或部分预留时整趟放弃，
 * 不留下取不到的幻影卸货项或无处卸货的已取物品。
 */
class BatchTourBuilderTest {

    @Test
    void outReservationMustCoverEveryPickedItem() {
        assertTrue(BatchTourBuilder.reservationCovers(1, 1));
        assertTrue(BatchTourBuilder.reservationCovers(3, 3));
        assertTrue(BatchTourBuilder.reservationCovers(5, 3));
        // 部分预留（并发下可用件数被别的 NPC 先占）视为失败
        assertFalse(BatchTourBuilder.reservationCovers(1, 3));
        assertFalse(BatchTourBuilder.reservationCovers(0, 1));
        assertFalse(BatchTourBuilder.reservationCovers(3, 0));
    }

    @Test
    void inReservationMustCoverPlannedWeight() {
        assertTrue(BatchTourBuilder.reservationCoversWeight(2.5, 2.5));
        assertTrue(BatchTourBuilder.reservationCoversWeight(3.0, 2.5));
        assertFalse(BatchTourBuilder.reservationCoversWeight(2.0, 2.5));
        assertFalse(BatchTourBuilder.reservationCoversWeight(0.0, 0.5));
        assertFalse(BatchTourBuilder.reservationCoversWeight(2.5, 0.0));
    }

    private record Stop(String id, int x, int y, int z) {}

    private static List<String> ids(List<Stop> stops) {
        return stops.stream().map(Stop::id).toList();
    }

    @Test
    void shortestPathOrderingSurvivesNonFiniteBoundaries() {
        List<Stop> small = List.of(
                new Stop("near", 12, 0, 0), new Stop("farBack", 2, 0, 0), new Stop("nearEnd", 28, 0, 0));
        // 健康对照：与既有精确解口径一致
        assertEquals(
                List.of("farBack", "near", "nearEnd"),
                ids(BatchTourBuilder.orderStopsShortestPath(
                        10.5, 0.5, 0, 30.5, 0.5, 0, small, Stop::x, Stop::y, Stop::z)));
        // 起点非有限（引擎坐标 NaN/∞）：旧实现 DP parent 链断裂回溯到 -1 崩溃；
        // 未知起点按中性边界计，仍返回完整排列且终点侧优化不变
        for (double badStart : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            List<Stop> ordered = BatchTourBuilder.orderStopsShortestPath(
                    badStart, 0.5, 0, 30.5, 0.5, 0, small, Stop::x, Stop::y, Stop::z);
            assertEquals(List.of("farBack", "near", "nearEnd"), ids(ordered));
        }
        // 终点非有限：旧实现不崩但末站任意；中性边界后按起点侧与站间最短排
        List<Stop> endBad = BatchTourBuilder.orderStopsShortestPath(
                10.5, 0.5, 0, Double.NaN, 0.5, 0, small, Stop::x, Stop::y, Stop::z);
        assertEquals(List.of("farBack", "near", "nearEnd"), ids(endBad));
        // 双端非有限：只优化站间路径，仍是完整排列
        List<Stop> bothBad = BatchTourBuilder.orderStopsShortestPath(
                Double.NaN, Double.NaN, 0, Double.POSITIVE_INFINITY, 0.5, 0,
                small, Stop::x, Stop::y, Stop::z);
        assertEquals(3, bothBad.size());
        assertTrue(ids(bothBad).containsAll(List.of("near", "farBack", "nearEnd")));

        // n > 7 走 2-opt：起点非有限时旧实现贪心首步选不到点（bestIdx=-1）崩溃
        List<Stop> large = List.of(
                new Stop("s80", 80, 0, 0), new Stop("s20", 20, 0, 0), new Stop("s60", 60, 0, 0),
                new Stop("s10", 10, 0, 0), new Stop("s90", 90, 0, 0), new Stop("s40", 40, 0, 0),
                new Stop("s70", 70, 0, 0), new Stop("s30", 30, 0, 0), new Stop("s50", 50, 0, 0));
        List<Stop> largeBadStart = BatchTourBuilder.orderStopsShortestPath(
                Double.NaN, 0.5, 0, 100.5, 0.5, 0, large, Stop::x, Stop::y, Stop::z);
        assertEquals(9, largeBadStart.size());
        assertEquals("s90", largeBadStart.get(largeBadStart.size() - 1).id());
        // 健康对照：2-opt 全程仍为 100
        List<Stop> largeOk = BatchTourBuilder.orderStopsShortestPath(
                0.5, 0.5, 0, 100.5, 0.5, 0, large, Stop::x, Stop::y, Stop::z);
        assertEquals("s10", largeOk.get(0).id());
        assertEquals("s90", largeOk.get(largeOk.size() - 1).id());
    }

    @Test
    void nearestNeighborDistanceDoesNotOverflowAtCoordinateExtremes() {
        // int 相减溢出会把极远点读成近点：先拓宽再相减后最近者仍是近点
        List<Stop> stops = List.of(
                new Stop("far", Integer.MAX_VALUE, 0, 0), new Stop("near", -5, 0, 0));
        List<Stop> ordered = BatchTourBuilder.orderStopsNearestNeighbor(
                Integer.MIN_VALUE, 0, stops, Stop::x, Stop::y);
        assertEquals(List.of("near", "far"), ids(ordered));
    }
}

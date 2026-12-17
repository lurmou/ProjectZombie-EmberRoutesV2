package emberroutes.warehouse;

import emberroutes.warehouse.WarehouseFastIndex.SquareTickTracker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 仓库巡检节拍器队列不变式：同一格节拍器在 AWAKE_QUEUE 中恰好一份。
 *
 * <p>回归背景：tickWarehouse poll 出节拍器后调用 scanSquareInternal，其结尾的
 * registerOrWakeTracker 见 awake=false 已把节拍器重新入队；旧 tick 代码随后又
 * modulate + add 一次，每巡检一次多一份重复条目，队列无界增长，卸载时
 * sleepAndRemoveTracker 的 PriorityQueue.remove 只删一份，残留条目还会误删
 * 重载后新建节拍器的 TRACKERS 映射。
 */
class WarehouseTickTrackerTest {

    @Test
    void probedTrackerStaysSingleEntryAcrossScanRequeueAndModulation() {
        long sqKey = ContainerDirtyQueue.packCoord(12345, 23456, 0);
        int baseline = WarehouseFastIndex.getAwakeTickerCount();
        SquareTickTracker tt = WarehouseFastIndex.registerOrWakeTracker(sqKey, "s-tracker-test", false);
        try {
            assertEquals(baseline + 1, WarehouseFastIndex.getAwakeTickerCount());
            int initialRate = tt.currentRate;

            // scan 阶段在 awake 时的非 urgent 唤醒不得重复入队
            WarehouseFastIndex.registerOrWakeTracker(sqKey, "s-tracker-test", false);
            assertEquals(baseline + 1, WarehouseFastIndex.getAwakeTickerCount());

            // 模拟 tick 巡检循环：scan 已重新入队（条目仍在队列中）时调制重入队仍须恰好一份
            long now = 1000L;
            for (int i = 0; i < 5; i++) {
                now += tt.currentRate;
                WarehouseFastIndex.requeueProbedTracker(tt, false, now);
                assertEquals(baseline + 1, WarehouseFastIndex.getAwakeTickerCount(),
                        "probe " + i + " must not duplicate the tracker entry");
                assertTrue(tt.awake);
                assertEquals(now + tt.currentRate, tt.nextTick);
            }
            // 无变化时速率逐步退避（+1/次，上限 TICK_MAX_RATE）
            assertEquals(Math.min(WarehouseFastIndex.TICK_MAX_RATE, initialRate + 5), tt.currentRate);

            // 有变化时速率回到最快档，仍恰好一份
            WarehouseFastIndex.requeueProbedTracker(tt, true, now + 1);
            assertEquals(WarehouseFastIndex.TICK_MIN_RATE, tt.currentRate);
            assertEquals(now + 1 + WarehouseFastIndex.TICK_MIN_RATE, tt.nextTick);
            assertEquals(baseline + 1, WarehouseFastIndex.getAwakeTickerCount());

            // urgent 唤醒同样不得重复入队
            WarehouseFastIndex.registerOrWakeTracker(sqKey, "s-tracker-test", true);
            assertEquals(baseline + 1, WarehouseFastIndex.getAwakeTickerCount());
            assertEquals(WarehouseFastIndex.TICK_MIN_RATE, tt.currentRate);
        } finally {
            WarehouseFastIndex.sleepAndRemoveTracker(sqKey);
        }
        assertEquals(baseline, WarehouseFastIndex.getAwakeTickerCount());
        assertFalse(tt.awake);
    }
}

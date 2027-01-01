package emberroutes.npc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 起身排队移动的序号契约：预留号必须真实占用序号空间，
 * 点火沿用预留号，被覆盖/清除时恰好结算一次。
 * 旧实现返回 moveSeq + 1 的影子号且不递增：排队被坐/睡/起身命令
 * 覆盖或清除后 settledSeq 永不推进，Lua onArrival 永不触发；
 * 连续两次排队还会拿到同一个号。
 */
class EmberLocomotionQueuedSeqTest {

    @Test
    void consecutiveReservationsNeverShareSeq() {
        long first = EmberLocomotionController.nextMoveSeq(5L);
        long second = EmberLocomotionController.nextMoveSeq(first);
        assertEquals(6L, first);
        assertEquals(7L, second);
    }

    @Test
    void queuedMoveAdoptsItsReservedSeqOnIgnition() {
        // 预留 6、尚未结算：点火沿用 6，与排队时返回给调用方的号一致
        assertEquals(6L, EmberLocomotionController.adoptOrNextMoveSeq(6L, 6L, 5L));
    }

    @Test
    void supersededOrSettledReservationGetsFreshSeq() {
        // 已有更新移动（moveSeq 已推进到 7）：旧预留 6 不得复用
        assertEquals(8L, EmberLocomotionController.adoptOrNextMoveSeq(6L, 7L, 5L));
        // 预留号已被结算：不得复用
        assertEquals(7L, EmberLocomotionController.adoptOrNextMoveSeq(6L, 6L, 6L));
        // 无预留（大脑内部排队）：正常发新号
        assertEquals(6L, EmberLocomotionController.adoptOrNextMoveSeq(0L, 5L, 5L));
    }

    @Test
    void settleQueuedMoveOnlyWhenLatestAndUnsettled() {
        assertTrue(EmberLocomotionController.shouldSettleQueuedMove(6L, 6L, 5L));
        // 已被更新移动取代：由更新移动的终态事件覆盖，不在此重复结算
        assertFalse(EmberLocomotionController.shouldSettleQueuedMove(6L, 7L, 5L));
        // 已结算：恰好一次，不重复
        assertFalse(EmberLocomotionController.shouldSettleQueuedMove(6L, 6L, 6L));
        // 无预留：无事可结算
        assertFalse(EmberLocomotionController.shouldSettleQueuedMove(0L, 5L, 5L));
    }

    @Test
    void combatPreemptSettlesOnlyActiveUnsettledTrip() {
        // 进行中行程被战斗抢占：同步结算为 INTERRUPTED
        assertTrue(EmberLocomotionController.shouldSettleOnCombatPreempt(true, 6L, 5L));
        // 已结算（重复 strafe / 已到达）：恰好一次，不重复
        assertFalse(EmberLocomotionController.shouldSettleOnCombatPreempt(true, 6L, 6L));
        // 未点火的排队预留号 active=false：不在此结算
        assertFalse(EmberLocomotionController.shouldSettleOnCombatPreempt(false, 6L, 5L));
        // 无行程：无事可结算
        assertFalse(EmberLocomotionController.shouldSettleOnCombatPreempt(false, 5L, 5L));
    }
}

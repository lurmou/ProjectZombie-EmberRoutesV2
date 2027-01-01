package emberroutes.npc.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 守卫锚点与折返资格回归：
 * <ul>
 *   <li>{@code WarehouseFastIndex.getSettlementAnchorTile} 契约只有 {@code {x, y}}
 *       （领地是 2D 矩形），旧代码读 {@code anchor[2]} 使守卫每次进入战斗/折返
 *       必抛 {@code ArrayIndexOutOfBoundsException}，站起/注视抑制/清理登记与
 *       折返移动都执行不到；</li>
 *   <li>未知据点的距离是 {@code Double.MAX_VALUE}，只看距离会把「据点没了」
 *       误读成「越过牵引绳」，守卫永久卡在折返叶。</li>
 * </ul>
 */
class GuardCombatNodeTest {

    @Test
    void twoElementAnchorYieldsCenterAtGroundLevel() {
        float[] center = GuardCombatNode.anchorCenter(new int[]{100, 200});
        assertNotNull(center);
        assertEquals(100.5F, center[0]);
        assertEquals(200.5F, center[1]);
        assertEquals(0.0F, center[2]);
    }

    @Test
    void missingAnchorYieldsNoCenter() {
        assertNull(GuardCombatNode.anchorCenter(null));
    }

    @Test
    void unknownSettlementNeverTriggersReturn() {
        // 据点被删除/领地为空：距离为 Double.MAX_VALUE，进入与持续两条路径都不得折返。
        assertFalse(GuardCombatNode.shouldReturnToPost(false, Double.MAX_VALUE, false));
        assertFalse(GuardCombatNode.shouldReturnToPost(false, Double.MAX_VALUE, true));
    }

    @Test
    void knownSettlementReturnsBeyondLeashOnly() {
        // 健康对照：越过 18m 牵引绳折返，恰在绳上与绳内不折返。
        assertTrue(GuardCombatNode.shouldReturnToPost(true, 18.01, false));
        assertFalse(GuardCombatNode.shouldReturnToPost(true, 18.0, false));
        assertFalse(GuardCombatNode.shouldReturnToPost(true, 0.0, false));
    }

    @Test
    void returningGuardContinuesUntilNearPost() {
        // 健康对照：已折返时持续到距领地 3m 内为止（滞回，避免绳边抖动）。
        assertTrue(GuardCombatNode.shouldReturnToPost(true, 3.01, true));
        assertFalse(GuardCombatNode.shouldReturnToPost(true, 3.0, true));
        assertFalse(GuardCombatNode.shouldReturnToPost(true, 0.0, true));
    }

    @Test
    void returnMoveIssuedOnceWhilePathPendingOrMoving() {
        // 首次下发；之后移动中（含异步寻路等待，isMoving 为真）不得每帧重发，
        // 否则上一代寻路请求被取消、回调作废，守卫原地活锁。
        assertTrue(GuardCombatNode.shouldReissueReturnMove(false, false, true, false, 0.0, 99.0));
        assertFalse(GuardCombatNode.shouldReissueReturnMove(true, false, true, false, 100.0, 0.0));
    }

    @Test
    void returnMoveReissuedOnAnchorChangeEvenWhileMoving() {
        // 锚点变化（据点迁移/领地重划）立即改向下发，不等重试时刻。
        assertTrue(GuardCombatNode.shouldReissueReturnMove(true, true, true, false, 0.0, 99.0));
    }

    @Test
    void returnMoveRetriedOnlyAfterStallTimeout() {
        // 已停滞但未到重试时刻不重发；恰到与超过重试时刻重发（健康重试路径）。
        assertFalse(GuardCombatNode.shouldReissueReturnMove(true, false, false, false, 2.9, 3.0));
        assertTrue(GuardCombatNode.shouldReissueReturnMove(true, false, false, false, 3.0, 3.0));
        assertTrue(GuardCombatNode.shouldReissueReturnMove(true, false, false, false, 9.0, 3.0));
    }

    @Test
    void returnMoveNotReissuedWhilePostureBarrierQueuesIt() {
        // 起身屏障已排队移动时不重复下发，避免反复结算排队移动。
        assertFalse(GuardCombatNode.shouldReissueReturnMove(true, false, false, true, 100.0, 0.0));
    }

    @Test
    void returnMoveNotSpunByNonFiniteClock() {
        // simTime 为 NaN 时比较恒假：不重发、不自旋，等时钟恢复或锚点变化。
        assertFalse(GuardCombatNode.shouldReissueReturnMove(true, false, false, false, Double.NaN, 0.0));
    }
}

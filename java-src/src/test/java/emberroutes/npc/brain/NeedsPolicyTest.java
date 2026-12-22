package emberroutes.npc.brain;

import emberroutes.npc.brain.NeedsPolicy.UrgentNeed;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NeedsPolicyTest {
    @Test
    void idleThresholdsTriggerAtExpectedLevels() {
        assertEquals(UrgentNeed.NONE, NeedsPolicy.evaluateUrgentNeed(0.24F, 0.19F, 0.64F, false, false, UrgentNeed.NONE));
        assertEquals(UrgentNeed.EAT, NeedsPolicy.evaluateUrgentNeed(0.25F, 0.30F, 0.80F, false, false, UrgentNeed.NONE));
        assertEquals(UrgentNeed.DRINK, NeedsPolicy.evaluateUrgentNeed(0.10F, 0.20F, 0.80F, false, false, UrgentNeed.NONE));
        assertEquals(UrgentNeed.SLEEP, NeedsPolicy.evaluateUrgentNeed(0.10F, 0.10F, 0.65F, false, false, UrgentNeed.NONE));
    }

    @Test
    void workingToleranceRaisesThresholdAndPreventsPingPong() {
        // Working suppresses mild hunger/thirst/fatigue below 0.50 / 0.50 / 0.80
        assertEquals(UrgentNeed.NONE, NeedsPolicy.evaluateUrgentNeed(0.49F, 0.49F, 0.79F, false, true, UrgentNeed.NONE));
        assertEquals(UrgentNeed.EAT, NeedsPolicy.evaluateUrgentNeed(0.50F, 0.10F, 0.10F, false, true, UrgentNeed.NONE));
        assertEquals(UrgentNeed.DRINK, NeedsPolicy.evaluateUrgentNeed(0.30F, 0.50F, 0.10F, false, true, UrgentNeed.NONE));
        assertEquals(UrgentNeed.SLEEP, NeedsPolicy.evaluateUrgentNeed(0.30F, 0.30F, 0.80F, false, true, UrgentNeed.NONE));

        // Bleeding always bypasses working suppression
        assertEquals(UrgentNeed.BANDAGE, NeedsPolicy.evaluateUrgentNeed(0.90F, 0.90F, 0.90F, true, true, UrgentNeed.NONE));
    }

    @Test
    void exitHysteresisRetainsCurrentNeedUntilSafeFloor() {
        assertEquals(UrgentNeed.EAT, NeedsPolicy.evaluateUrgentNeed(0.15F, 0.0F, 0.0F, false, false, UrgentNeed.EAT));
        assertEquals(UrgentNeed.NONE, NeedsPolicy.evaluateUrgentNeed(0.10F, 0.0F, 0.0F, false, false, UrgentNeed.EAT));

        assertEquals(UrgentNeed.DRINK, NeedsPolicy.evaluateUrgentNeed(0.0F, 0.15F, 0.0F, false, false, UrgentNeed.DRINK));
        assertEquals(UrgentNeed.NONE, NeedsPolicy.evaluateUrgentNeed(0.0F, 0.10F, 0.0F, false, false, UrgentNeed.DRINK));

        assertEquals(UrgentNeed.SLEEP, NeedsPolicy.evaluateUrgentNeed(0.0F, 0.0F, 0.25F, false, false, UrgentNeed.SLEEP));
        assertEquals(UrgentNeed.NONE, NeedsPolicy.evaluateUrgentNeed(0.0F, 0.0F, 0.15F, false, false, UrgentNeed.SLEEP));
    }

    @Test
    void unavailableNeedFallsThroughToNextExecutableNeed() {
        // 无食物：口渴/疲倦不再被饥饿遮蔽；只有饥饿时仍为 NONE（健康对照）
        assertEquals(UrgentNeed.DRINK, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.90F, 0.0F, false, false, UrgentNeed.NONE, true, false, true));
        assertEquals(UrgentNeed.SLEEP, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.0F, 0.90F, false, false, UrgentNeed.NONE, true, false, true));
        assertEquals(UrgentNeed.NONE, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.0F, 0.0F, false, false, UrgentNeed.NONE, true, false, true));
        // 无水：落到睡觉；现行喝水滞回耗尽水时落到进食
        assertEquals(UrgentNeed.SLEEP, NeedsPolicy.evaluateUrgentNeed(
                0.0F, 0.90F, 0.90F, false, false, UrgentNeed.NONE, true, true, false));
        assertEquals(UrgentNeed.EAT, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.15F, 0.0F, false, false, UrgentNeed.DRINK, true, true, false));
        // 无绷带：流血不遮蔽进食，现行进食滞回保留
        assertEquals(UrgentNeed.EAT, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.90F, 0.0F, true, false, UrgentNeed.NONE, false, true, true));
        assertEquals(UrgentNeed.EAT, NeedsPolicy.evaluateUrgentNeed(
                0.15F, 0.0F, 0.0F, true, false, UrgentNeed.EAT, false, true, true));
        // 绷带与食物都缺：落到喝水；三者都缺：落到睡觉
        assertEquals(UrgentNeed.DRINK, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.90F, 0.0F, true, false, UrgentNeed.NONE, false, false, true));
        assertEquals(UrgentNeed.SLEEP, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.90F, 0.90F, true, false, UrgentNeed.NONE, false, false, false));
        // 现行进食滞回中食物耗尽：落到喝水
        assertEquals(UrgentNeed.DRINK, NeedsPolicy.evaluateUrgentNeed(
                0.15F, 0.30F, 0.0F, false, false, UrgentNeed.EAT, true, false, true));
        // 全部可用时口径不变（健康对照）
        assertEquals(UrgentNeed.BANDAGE, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.90F, 0.90F, true, false, UrgentNeed.NONE, true, true, true));
        assertEquals(UrgentNeed.EAT, NeedsPolicy.evaluateUrgentNeed(
                0.90F, 0.90F, 0.0F, false, false, UrgentNeed.NONE, true, true, true));
    }
}

package emberroutes.npc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全局大脑时钟步长归一回归：一帧非有限 dt 不得毒化 brainSimTimeSec，
 * 健康步长（含倍速大步长、暂停 0）逐字不变，已毒化存量自愈。
 */
class BrainClockMathTest {

    private static final double EPS = 1e-12;

    @Test
    void healthyEngineDeltaWinsUnchanged() {
        assertEquals(0.016, BrainClockMath.resolveStepDt(true, 0.016, 0.02), EPS);
        // 倍速大步长不钳制
        assertEquals(2.5, BrainClockMath.resolveStepDt(true, 2.5, 0.02), EPS);
    }

    @Test
    void engineZeroOrNegativeFallsBackToLua() {
        assertEquals(0.02, BrainClockMath.resolveStepDt(true, 0.0, 0.02), EPS);
        assertEquals(0.02, BrainClockMath.resolveStepDt(true, -1.0, 0.02), EPS);
        assertEquals(0.02, BrainClockMath.resolveStepDt(false, 0.016, 0.02), EPS);
    }

    @Test
    void nonFiniteEngineDeltaFallsBackInsteadOfPoisoning() {
        assertEquals(0.02, BrainClockMath.resolveStepDt(true, Double.NaN, 0.02), EPS);
        assertEquals(0.02, BrainClockMath.resolveStepDt(true, Double.POSITIVE_INFINITY, 0.02), EPS);
        assertEquals(0.02, BrainClockMath.resolveStepDt(true, Double.NEGATIVE_INFINITY, 0.02), EPS);
    }

    @Test
    void nonFiniteOrNegativeLuaDtCountsAsNoTime() {
        assertEquals(0.0, BrainClockMath.resolveStepDt(false, 0.0, Double.NaN), EPS);
        assertEquals(0.0, BrainClockMath.resolveStepDt(false, 0.0, Double.POSITIVE_INFINITY), EPS);
        assertEquals(0.0, BrainClockMath.resolveStepDt(true, Double.POSITIVE_INFINITY, Double.NaN), EPS);
        assertEquals(0.0, BrainClockMath.resolveStepDt(false, 0.0, -0.5), EPS);
        assertEquals(0.0, BrainClockMath.resolveStepDt(false, 0.0, 0.0), EPS);
    }

    @Test
    void advanceKeepsHealthyClockAndSelfHealsPoisonedStock() {
        assertEquals(10.016, BrainClockMath.advanceSimTime(10.0, 0.016), EPS);
        assertEquals(0.016, BrainClockMath.advanceSimTime(0.0, 0.016), EPS);
        // 已毒化存量：重置后继续推进，不永久 NaN/Infinity
        assertEquals(0.016, BrainClockMath.advanceSimTime(Double.NaN, 0.016), EPS);
        assertEquals(0.016, BrainClockMath.advanceSimTime(Double.POSITIVE_INFINITY, 0.016), EPS);
        assertEquals(0.016, BrainClockMath.advanceSimTime(-5.0, 0.016), EPS);
        // 坏步长不推进也不毒化
        assertEquals(10.0, BrainClockMath.advanceSimTime(10.0, Double.NaN), EPS);
        assertEquals(10.0, BrainClockMath.advanceSimTime(10.0, Double.POSITIVE_INFINITY), EPS);
        // 有限大数溢出冻结原值，不写成 Infinity
        double frozen = BrainClockMath.advanceSimTime(1e308, 1e308);
        assertTrue(Double.isFinite(frozen));
        assertEquals(1e308, frozen, 0.0);
    }

    @Test
    void actionDtGuardsNonFiniteButKeepsPauseZero() {
        assertEquals(0.016, BrainClockMath.resolveActionDt(true, 0.016), EPS);
        assertEquals(0.0, BrainClockMath.resolveActionDt(true, 0.0), EPS);
        assertEquals(0.0, BrainClockMath.resolveActionDt(true, -1.0), EPS);
        assertEquals(BrainClockMath.NOMINAL_FRAME_SEC,
                BrainClockMath.resolveActionDt(false, 0.016), EPS);
        assertEquals(BrainClockMath.NOMINAL_FRAME_SEC,
                BrainClockMath.resolveActionDt(true, Double.NaN), EPS);
        assertEquals(BrainClockMath.NOMINAL_FRAME_SEC,
                BrainClockMath.resolveActionDt(true, Double.POSITIVE_INFINITY), EPS);
    }
}

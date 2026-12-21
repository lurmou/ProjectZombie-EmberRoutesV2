package emberroutes.npc;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmberTargetProjectorTest {
    private static final double STEP = Math.PI * 2.0 / 16.0;

    @Test
    void ringSampleOrderStartsAtBaseAngleAndAlternatesOutward() {
        // 偏好顺序（步数）：0、-1、+1、-2、+2、…、-7、+7、-8
        int[] expectedSteps = {0, -1, 1, -2, 2, -3, 3, -4, 4, -5, 5, -6, 6, -7, 7, -8};
        for (int i = 0; i < expectedSteps.length; i++) {
            assertEquals(expectedSteps[i] * STEP, EmberTargetProjector.ringSampleOffset(i), 1.0E-12,
                    "sample " + i);
        }
    }

    @Test
    void ringSampleOffsetsCoverWholeRingWithoutDuplicates() {
        Set<Long> seen = new HashSet<>();
        double prevAbs = -1.0;
        for (int i = 0; i < 16; i++) {
            double offset = EmberTargetProjector.ringSampleOffset(i);
            long steps = Math.round(offset / STEP);
            // -8 与 +8 同角，归一后 16 个方向互不相同
            long normalized = ((steps % 16) + 16) % 16;
            assertTrue(seen.add(normalized), "duplicate direction at sample " + i);
            assertTrue(Math.abs(offset) >= prevAbs, "preference must not move closer at sample " + i);
            prevAbs = Math.abs(offset);
        }
        assertEquals(16, seen.size());
    }

    @Test
    void firstStandableInRingIsClosestToBaseAngle() {
        // 同环候选距离恒等，胜负只能由采样偏好顺序决定：
        // 任一可站立集合下，第一个被采样到的即偏离 baseAngle 最小者（同幅度左侧优先）。
        boolean[][] standableSets = {
            {true, true, true, true},
            {false, true, true, true},
            {false, false, true, true},
            {false, true, false, false},
            {false, false, false, true},
        };
        int[] expectedFirst = {0, 1, 2, 1, 3};
        for (int c = 0; c < standableSets.length; c++) {
            int first = -1;
            for (int i = 0; i < standableSets[c].length; i++) {
                if (standableSets[c][i]) {
                    first = i;
                    break;
                }
            }
            assertEquals(expectedFirst[c], first);
            for (int i = 0; i < standableSets[c].length; i++) {
                if (standableSets[c][i] && i != first) {
                    assertTrue(Math.abs(EmberTargetProjector.ringSampleOffset(first))
                            <= Math.abs(EmberTargetProjector.ringSampleOffset(i)));
                }
            }
        }
    }
}

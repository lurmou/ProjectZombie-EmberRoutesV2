package emberroutes.npc.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SettlementDangerFieldTest {
    @Test
    void anchorMustNotMoveTowardThreat() {
        // 威胁在 3 格外（distSq=9）：落在威胁格（0）或与当前位置等距（9）的室内锚点都拒绝，
        // 背向 6 格（36）接受
        assertFalse(SettlementDangerField.isAnchorThreatDistanceAcceptable(0.0F, 9.0F));
        assertFalse(SettlementDangerField.isAnchorThreatDistanceAcceptable(9.0F, 9.0F));
        assertTrue(SettlementDangerField.isAnchorThreatDistanceAcceptable(36.0F, 9.0F));

        // 威胁贴脸（distSq=1）：只要比当前位置更远即可，2 格外（4）接受、等距拒绝
        assertTrue(SettlementDangerField.isAnchorThreatDistanceAcceptable(4.0F, 1.0F));
        assertFalse(SettlementDangerField.isAnchorThreatDistanceAcceptable(1.0F, 1.0F));
    }

    @Test
    void anchorMustStayOutsideSixTilesWhenThreatIsFar() {
        // 威胁在 11 格外（distSq=121）：锚点进入威胁 6 格内（25）或恰在 6 格（36）拒绝，
        // 8 格外（64）的安全室仍接受（健康形态：比当前位置近但仍在 6 格外）
        assertFalse(SettlementDangerField.isAnchorThreatDistanceAcceptable(25.0F, 121.0F));
        assertFalse(SettlementDangerField.isAnchorThreatDistanceAcceptable(36.0F, 121.0F));
        assertTrue(SettlementDangerField.isAnchorThreatDistanceAcceptable(64.0F, 121.0F));

        // 威胁恰在 6 格（distSq=36）：锚点必须严格更远
        assertFalse(SettlementDangerField.isAnchorThreatDistanceAcceptable(36.0F, 36.0F));
        assertTrue(SettlementDangerField.isAnchorThreatDistanceAcceptable(49.0F, 36.0F));
    }

    @Test
    void anchorDistanceUsesNearestOfAllThreats() {
        // 最近威胁在东 3 格、第二只在西 9 格：背向候选（西 12 格）离最近威胁 15 格，
        // 但离第二只只有 3 格——最近距离平方应为 9，门禁据此拒绝（当前最近距平方也是 9，
        // 锚点并不比原地更安全）；北 12 格候选离两只都远，接受。
        float[] xs = {3.5F, -8.5F};
        float[] ys = {0.5F, 0.5F};
        float[] zs = {0.0F, 0.0F};
        float westSq = SettlementDangerField.nearestThreatDistSq(-11.5F, 0.5F, 0.0F, xs, ys, zs, 2);
        assertEquals(9.0F, westSq, 0.001F);
        assertFalse(SettlementDangerField.isAnchorThreatDistanceAcceptable(westSq, 9.0F));
        float northSq = SettlementDangerField.nearestThreatDistSq(0.5F, 12.5F, 0.0F, xs, ys, zs, 2);
        assertEquals(153.0F, northSq, 0.001F);
        assertTrue(SettlementDangerField.isAnchorThreatDistanceAcceptable(northSq, 9.0F));

        // 健康形态：只有一只威胁时与旧口径一致（西 12 格离它 15 格）；
        // 第二只在西 20 格时西 12 格锚点离它 8 格（64 > 36），仍接受。
        assertEquals(225.0F,
                SettlementDangerField.nearestThreatDistSq(-11.5F, 0.5F, 0.0F, xs, ys, zs, 1), 0.001F);
        float[] farXs = {3.5F, -19.5F};
        float farSq = SettlementDangerField.nearestThreatDistSq(-11.5F, 0.5F, 0.0F, farXs, ys, zs, 2);
        assertEquals(64.0F, farSq, 0.001F);
        assertTrue(SettlementDangerField.isAnchorThreatDistanceAcceptable(farSq, 9.0F));

        // 不同楼层的样本不构成约束；无样本返回 +∞ 不拦截。
        float[] upperZs = {0.0F, 3.0F};
        assertEquals(225.0F,
                SettlementDangerField.nearestThreatDistSq(-11.5F, 0.5F, 0.0F, xs, ys, upperZs, 2), 0.001F);
        assertEquals(Float.POSITIVE_INFINITY,
                SettlementDangerField.nearestThreatDistSq(0.5F, 0.5F, 0.0F, xs, ys, zs, 0));
    }
}

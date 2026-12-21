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
}

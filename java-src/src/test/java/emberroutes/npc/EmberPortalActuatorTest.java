package emberroutes.npc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmberPortalActuatorTest {

    @Test
    void uncrossedNpcHeldInOpenCloseOverlapBandDoesNotAutoClose() {
        // 开门提前量 1.15 > 关门最小距离 1.12：未穿门停在重叠带内关门，
        // 下一帧门户处理又会重新开门，逐帧振荡。带内（含两端）不得关。
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, -1.0F, 1.12F, false));
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, -1.0F, 1.14F, false));
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, -1.0F, 1.15F, false));
        // 恰在门边平面上同样未穿门，带内不关。
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, 0.0F, 1.14F, false));
    }

    @Test
    void uncrossedNpcRetreatingBeyondOpenAdvanceStillClosesDoor() {
        // 健康对照：放弃穿门退到提前量之外，退让带门照常（且不会被重新打开）。
        assertTrue(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, -1.0F, 1.16F, false));
        assertTrue(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, 0.0F, 2.00F, false));
        // 退让但仍在最小距离内不关。
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, -1.0F, 1.05F, false));
    }

    @Test
    void crossedNpcClosesAtMinDistanceOnFarSide() {
        // 健康对照：已穿到开门侧对面，达到最小距离即关，不必等退到提前量外。
        assertTrue(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, 1.0F, 1.12F, false));
        assertTrue(EmberPortalActuator.shouldAutoCloseOpenedDoor(1.0F, -1.0F, 1.14F, false));
        // 穿门后尚未走够最小距离不关。
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, 1.0F, 1.11F, false));
    }

    @Test
    void occupiedDoorwayNeverAutoCloses() {
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, 1.0F, 1.50F, true));
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, -1.0F, 2.00F, true));
        assertFalse(EmberPortalActuator.shouldAutoCloseOpenedDoor(-1.0F, 1.0F, Float.NaN, false));
    }

    @Test
    void doorEdgeSideSignFollowsEdgeDirection() {
        // 东向门边 a(10,10)->b(11,10)，边中点 (11.0, 10.5)。
        assertEquals(-1.0F, EmberPortalActuator.doorEdgeSideSign(9.9F, 10.5F, 10, 10, 11, 10));
        assertEquals(1.0F, EmberPortalActuator.doorEdgeSideSign(12.1F, 10.5F, 10, 10, 11, 10));
        assertEquals(0.0F, EmberPortalActuator.doorEdgeSideSign(11.0F, 10.5F, 10, 10, 11, 10));
        // 南向门边 a(10,10)->b(10,11)，边中点 (10.5, 11.0)；横向偏移不改变侧别。
        assertEquals(-1.0F, EmberPortalActuator.doorEdgeSideSign(13.5F, 9.9F, 10, 10, 10, 11));
        assertEquals(1.0F, EmberPortalActuator.doorEdgeSideSign(8.5F, 12.1F, 10, 10, 10, 11));
    }

    @Test
    void garageDoorEdgeBelongsToSouthEastSquare() {
        // 北/西边车库门段归属南/东侧格：南向/东向进入时门在目标格，
        // 北向/西向退出时门在出发格。恒查出发格会漏检进入、误判室内背离移动。
        assertTrue(EmberCorridor.edgeOwnedByTargetSquare(0, 1));
        assertTrue(EmberCorridor.edgeOwnedByTargetSquare(1, 0));
        assertFalse(EmberCorridor.edgeOwnedByTargetSquare(0, -1));
        assertFalse(EmberCorridor.edgeOwnedByTargetSquare(-1, 0));
    }
}

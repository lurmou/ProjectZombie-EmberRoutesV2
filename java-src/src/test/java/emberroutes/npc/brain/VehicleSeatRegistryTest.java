package emberroutes.npc.brain;

import emberroutes.npc.brain.VehicleSeatRegistry.SeatAllocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VehicleSeatRegistryTest {

    @BeforeEach
    void cleanRegistry() {
        VehicleSeatRegistry.reset();
    }

    @Test
    void driverSeatZeroIsNeverAllocated() {
        Object car = new Object();
        boolean[] installed = { true, true };
        boolean[] occupied = { false, true }; // 驾驶位 0 空，副驾 1 已占
        String[] seated = { null, "npc_1" };
        boolean[] direct = { true, true };
        boolean[][] canSwitch = {
            { false, true },
            { true, false }
        };
        float[] distSq = { 0.5F, 1.0F };

        assertFalse(VehicleSeatRegistry.hasCandidateSeat(
                car, "npc_2", 2, installed, occupied, seated, direct, canSwitch));
        assertNull(VehicleSeatRegistry.chooseAndReserve(
                car, "npc_2", 2, installed, occupied, seated, direct, canSwitch, distSq));
    }

    @Test
    void deepSeatFirstDualLockAndTransitReleaseUnblocksSecondFollower() {
        Object van = new Object();
        // 4 座厢式车：0=主驾, 1=前右直通外门, 2=后右深座(无直通外门), 3=后左深座(无直通外门)
        boolean[] installed = { true, true, true, true };
        boolean[] occupied = { true, false, false, false };
        String[] seated = { null, null, null, null };
        boolean[] direct = { true, true, false, false };
        boolean[][] canSwitch = new boolean[4][4];
        canSwitch[1][2] = true;
        canSwitch[1][3] = true;
        canSwitch[2][1] = true;
        canSwitch[3][1] = true;
        float[] distSq = { 9.0F, 1.0F, 99.0F, 99.0F };

        SeatAllocation a1 = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_1", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(a1);
        assertFalse(a1.shiftRequested());
        assertEquals(2, a1.finalSeat(), "Earliest follower must take deep seat 2 first");
        assertEquals(1, a1.transitEntrySeat(), "Must dual-lock doorway seat 1 during approach");

        // npc_1 仍在走去车门期间，npc_2 不能抢同一扇门中转位 1
        assertTrue(VehicleSeatRegistry.isSeatReservedByOther(van, 1, "npc_2"));
        assertTrue(VehicleSeatRegistry.isSeatReservedByOther(van, 2, "npc_2"));
        SeatAllocation a2Blocked = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNull(a2Blocked);

        // npc_1 进入车厢并换到深座 2 后，调用 releaseTransitSeat 释放门口锁 1（保留 2）
        occupied[2] = true;
        seated[2] = "npc_1";
        VehicleSeatRegistry.releaseTransitSeat("npc_1");
        assertFalse(VehicleSeatRegistry.isSeatReservedByOther(van, 1, "npc_2"));
        assertTrue(VehicleSeatRegistry.isSeatReservedByOther(van, 2, "npc_2"));

        // npc_2 现在可以立刻借 1 号门进入深座 3
        SeatAllocation a2 = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(a2);
        assertEquals(3, a2.finalSeat());
        assertEquals(1, a2.transitEntrySeat());
    }

    @Test
    void doorwayOccupantReceivesShiftOrderAndPreventsMultiNpcDeepSeatCollision() {
        Object van = new Object();
        boolean[] installed = { true, true, true, true };
        boolean[] occupied = { true, true, false, false }; // npc_1 坐在门口 1，深座 2/3 空
        String[] seated = { null, "npc_1", null, null };
        boolean[] direct = { true, true, false, false };
        boolean[][] canSwitch = new boolean[4][4];
        canSwitch[1][2] = true;
        canSwitch[1][3] = true;
        float[] distSq = { 9.0F, 1.0F, 99.0F, 99.0F };

        assertTrue(VehicleSeatRegistry.hasCandidateSeat(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch));

        SeatAllocation shiftAlloc = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(shiftAlloc);
        assertTrue(shiftAlloc.shiftRequested());
        assertEquals("npc_1", shiftAlloc.shiftBlockerNpcId());
        assertEquals(2, shiftAlloc.shiftTargetSeat());
        assertEquals(1, shiftAlloc.transitEntrySeat(),
                "Waiter must wait at the doorway seat being vacated");

        // 若同一瞬第 3 名随从也申请上车，不得向同一个深座/同一名堵门者重复撞车派单
        SeatAllocation secondShift = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_3", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNull(secondShift);

        // npc_1 消费一次让道指令后立刻清空，避免重复触发
        assertEquals(2, VehicleSeatRegistry.consumeDoorwayShiftTarget(van, "npc_1"));
        assertEquals(-1, VehicleSeatRegistry.consumeDoorwayShiftTarget(van, "npc_1"));

        // 验证 releaseForNpc 与 StateScope.defer 清理契约
        VehicleSeatRegistry.releaseForNpc("npc_2");
        VehicleSeatRegistry.reset();
        assertFalse(VehicleSeatRegistry.isSeatReservedByOther(van, 2, "npc_3"));
    }

    @Test
    void doorwayShiftAllocationCarriesNonFrontDoorwaySeatForWaiter() {
        Object van = new Object();
        // 6 座：1=前右直通(玩家占), 2=深座空, 3=后右直通(npc_1 堵门), 4=深座占, 5=后左直通(玩家占)
        boolean[] installed = { true, true, true, true, true, true };
        boolean[] occupied = { true, true, false, true, true, true };
        String[] seated = { null, null, null, "npc_1", "npc_a", null };
        boolean[] direct = { true, true, false, true, false, true };
        boolean[][] canSwitch = new boolean[6][6];
        canSwitch[3][2] = true;
        float[] distSq = { 9.0F, 1.0F, 99.0F, 4.0F, 99.0F, 16.0F };

        SeatAllocation shift = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 6, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(shift);
        assertTrue(shift.shiftRequested());
        assertEquals("npc_1", shift.shiftBlockerNpcId());
        assertEquals(2, shift.shiftTargetSeat());
        assertEquals(3, shift.transitEntrySeat(),
                "Waiter must wait at doorway seat 3, not fall back to front seat 1");
    }

    @Test
    void doorwayShiftSettleMovesReservationOffTheDoorwaySeat() {
        Object van = new Object();
        boolean[] installed = { true, true, true, true };
        // npc_1 上车时深座 2/3 都有人，只能直通分配门口座 1（预约 final=transit=1）
        boolean[] occupied = { true, false, true, true };
        String[] seated = { null, null, "npc_a", "npc_b" };
        boolean[] direct = { true, true, false, false };
        boolean[][] canSwitch = new boolean[4][4];
        canSwitch[1][2] = true;
        canSwitch[1][3] = true;
        float[] distSq = { 9.0F, 1.0F, 99.0F, 99.0F };

        SeatAllocation a1 = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_1", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(a1);
        assertEquals(1, a1.finalSeat());
        occupied[1] = true;
        seated[1] = "npc_1";
        VehicleSeatRegistry.confirmSettledSeat(van, "npc_1", 1);

        // 深座乘客下车后 npc_2 申请上车：门口 npc_1 收到让道指令换入深座 2
        occupied[2] = false;
        seated[2] = null;
        occupied[3] = false;
        seated[3] = null;
        SeatAllocation shift = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(shift);
        assertTrue(shift.shiftRequested());
        assertEquals(2, VehicleSeatRegistry.consumeDoorwayShiftTarget(van, "npc_1"));

        // npc_1 实际落座深座 2：预约必须跟随物理座位，门口座 1 不得继续被锁
        occupied[1] = false;
        seated[1] = null;
        occupied[2] = true;
        seated[2] = "npc_1";
        VehicleSeatRegistry.confirmSettledSeat(van, "npc_1", 2);
        assertFalse(VehicleSeatRegistry.isSeatReservedByOther(van, 1, "npc_2"),
                "Doorway seat must be released after the occupant shifts deep");
        assertTrue(VehicleSeatRegistry.isSeatReservedByOther(van, 2, "npc_2"));

        SeatAllocation a2 = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(a2, "Follower must be able to board after the doorway shift settles");
        assertEquals(3, a2.finalSeat());
        assertEquals(1, a2.transitEntrySeat());
    }

    @Test
    void failedDeepSwitchSettleDoesNotLeakDeepReservation() {
        Object van = new Object();
        boolean[] installed = { true, true, true, true };
        boolean[] occupied = { true, false, false, false };
        String[] seated = { null, null, null, null };
        boolean[] direct = { true, true, false, false };
        boolean[][] canSwitch = new boolean[4][4];
        canSwitch[1][2] = true;
        canSwitch[1][3] = true;
        float[] distSq = { 9.0F, 1.0F, 99.0F, 99.0F };

        // npc_1 深座优先分配 2（中转 1），但进车后换座失败、实际留在门口座 1
        SeatAllocation a1 = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_1", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(a1);
        assertEquals(2, a1.finalSeat());
        occupied[1] = true;
        seated[1] = "npc_1";
        VehicleSeatRegistry.confirmSettledSeat(van, "npc_1", 1);
        assertFalse(VehicleSeatRegistry.isSeatReservedByOther(van, 2, "npc_2"),
                "Deep seat reservation must not leak when the switch never happened");
        assertTrue(VehicleSeatRegistry.isSeatReservedByOther(van, 1, "npc_2"));

        // 之后让道换入深座 2 落座，门口释放、npc_2 可借门进深座 3
        SeatAllocation shift = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(shift);
        assertTrue(shift.shiftRequested());
        assertEquals(2, VehicleSeatRegistry.consumeDoorwayShiftTarget(van, "npc_1"));
        occupied[1] = false;
        seated[1] = null;
        occupied[2] = true;
        seated[2] = "npc_1";
        VehicleSeatRegistry.confirmSettledSeat(van, "npc_1", 2);
        SeatAllocation a2 = VehicleSeatRegistry.chooseAndReserve(
                van, "npc_2", 4, installed, occupied, seated, direct, canSwitch, distSq);
        assertNotNull(a2);
        assertEquals(3, a2.finalSeat());
        assertEquals(1, a2.transitEntrySeat());
    }

    @Test
    void confirmSettledSeatRecordsPhysicalSeatAndIgnoresDriverSeat() {
        Object van = new Object();
        // 无预约的在车随从落座深座后补记物理座位，防深座被重复分配
        VehicleSeatRegistry.confirmSettledSeat(van, "npc_1", 2);
        assertTrue(VehicleSeatRegistry.isSeatReservedByOther(van, 2, "npc_2"));
        assertFalse(VehicleSeatRegistry.isSeatReservedByOther(van, 1, "npc_2"));
        assertEquals(2, VehicleSeatRegistry.getReservedFinalSeat(van, "npc_1"));

        // 驾驶位/空参数不落记
        VehicleSeatRegistry.confirmSettledSeat(van, "npc_2", 0);
        VehicleSeatRegistry.confirmSettledSeat(null, "npc_3", 1);
        VehicleSeatRegistry.confirmSettledSeat(van, "", 1);
        assertEquals(-1, VehicleSeatRegistry.getReservedFinalSeat(van, "npc_2"));
        assertEquals(-1, VehicleSeatRegistry.getReservedFinalSeat(van, "npc_3"));
    }
}

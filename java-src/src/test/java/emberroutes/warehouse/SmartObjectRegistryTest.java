package emberroutes.warehouse;

import emberroutes.warehouse.SmartSlot.ContainerLease;
import emberroutes.warehouse.SmartSlot.LeaseStatus;
import emberroutes.warehouse.SmartSlot.SlotKind;
import emberroutes.warehouse.SmartSlot.SmartSlotLease;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SmartObjectRegistryTest {
    @BeforeEach
    void setUp() {
        SmartObjectRegistry.reset();
    }

    @AfterEach
    void tearDown() {
        SmartObjectRegistry.reset();
    }

    @Test
    void multiTileBedRequiresAllSubTilesToActivateAndInvalidatesOnAnyUnload() {
        // 2x2 double bed straddling chunk (0,1) [x=7] and chunk (1,1) [x=8], origin (7, 10, 0)
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 10, 0, 0, 0, 2, 2);
        assertEquals(0, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));

        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 11, 0, 0, 1, 2, 2);
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 8, 10, 0, 1, 0, 2, 2);
        assertEquals(0, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));

        // 4th sub-tile loads -> single origin slot "7:10:0#BED" activates
        SmartSlot slot = SmartObjectRegistry.registerTile("s1", SlotKind.BED, 8, 11, 0, 1, 1, 2, 2);
        assertNotNull(slot);
        assertEquals("7:10:0#BED", slot.getSlotId());
        assertTrue(slot.isActive());
        assertEquals(1, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));

        SmartSlotLease lease = SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.BED, "npc_1", 6.5F, 10.5F, 0, 10.0, 30.0, null);
        assertNotNull(lease);
        assertTrue(lease.isValid());
        assertEquals(LeaseStatus.ACTIVE, lease.getStatus());

        // Unloading ONLY non-origin sub-tile (8, 10, 0) deactivates whole bed and invalidates lease
        SmartObjectRegistry.unregisterSquare("s1", 8, 10, 0);
        assertFalse(slot.isActive());
        assertEquals(0, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));
        assertFalse(lease.isValid());
        assertEquals(LeaseStatus.INVALIDATED, lease.getStatus());
    }

    @Test
    void seatAcquisitionRespectsPhysicalStandUpBarrierAndTtlRecovery() {
        SmartObjectRegistry.registerTile("s1", SlotKind.SEAT, 10, 10, 0, 0, 0, 1, 1);
        SmartObjectRegistry.registerTile("s1", SlotKind.SEAT, 25, 25, 0, 0, 0, 1, 1);

        // NPC 1 claims nearest seat (10, 10)
        SmartSlotLease lease1 = SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_1", 11.0F, 10.0F, 0, 5.0, 30.0, null);
        assertNotNull(lease1);
        assertEquals("10:10:0#SEAT", lease1.getSlotId());

        // Logical lease released upon StateScope.close(), BUT physical STANDING_UP lock still active!
        SmartObjectRegistry.releaseLease(lease1);
        assertEquals(LeaseStatus.RELEASED, lease1.getStatus());

        AtomicBoolean npc1StillStandingUpOn10x10 = new AtomicBoolean(true);
        SmartSlotLease lease2 = SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_2", 11.0F, 10.0F, 0, 5.5, 30.0,
                slot -> !(npc1StillStandingUpOn10x10.get() && slot.originX == 10 && slot.originY == 10));
        assertNotNull(lease2);
        assertEquals("25:25:0#SEAT", lease2.getSlotId(),
                "Physical stand-up lock must prevent npc_2 from claiming 10:10 until npc_1 reaches STANDING");

        // Once npc_1 finishes standing up, 10:10 becomes acquirable again
        npc1StillStandingUpOn10x10.set(false);
        assertTrue(SmartObjectRegistry.hasAvailableSlot(
                "s1", SlotKind.SEAT, "npc_3", 6.0, slot -> slot.originX == 10));

        // TTL expiry self-heals a leaked 30s lease without manual unlock
        SmartSlotLease tempLease = SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_3", 10.0F, 10.0F, 0, 10.0, 30.0, null);
        assertNotNull(tempLease);
        assertNull(SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_4", 10.0F, 10.0F, 0, 20.0, 30.0,
                slot -> slot.originX == 10));
        SmartSlotLease recovered = SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_4", 10.0F, 10.0F, 0, 41.0, 30.0,
                slot -> slot.originX == 10);
        assertNotNull(recovered, "Expired TTL lease must auto-recover for another NPC");
        assertEquals("npc_4", recovered.getSlot().getOccupiedByNpcId());
    }

    @Test
    void trimOutsideRectsDeregistersSeatsInTrimmedTerritory() {
        SmartObjectRegistry.registerTile("s1", SlotKind.SEAT, 5, 5, 0, 0, 0, 1, 1);
        SmartObjectRegistry.registerTile("s1", SlotKind.SEAT, 15, 5, 0, 0, 0, 1, 1);
        assertEquals(2, SmartObjectRegistry.getActiveCount("s1", SlotKind.SEAT));

        SmartObjectRegistry.trimOutsideRects("s1", List.of(new int[]{0, 0, 10, 10}));
        assertEquals(1, SmartObjectRegistry.getActiveCount("s1", SlotKind.SEAT));
        assertNotNull(SmartObjectRegistry.getSlot("s1", "5:5:0#SEAT"));
        assertNull(SmartObjectRegistry.getSlot("s1", "15:5:0#SEAT"));
    }

    @Test
    void crossBoundaryMultiTileFurnitureStaysInactiveUntilTerritoryCoversAllTiles() {
        // 先同步领地 [0,0,10,10]（trim 记录矩形），再注册横跨边界的 2x1 床：
        // 内侧格 (9,5) 可注册，外侧格 (10,5) 必须被门控拒绝——旧 probe 路径会把
        // 外侧兄弟格无条件重注册，trim 后同一次 sync 内复活并打掉租约。
        SmartObjectRegistry.trimOutsideRects("s1", List.of(new int[]{0, 0, 10, 10}));
        assertNotNull(SmartObjectRegistry.registerTile("s1", SlotKind.BED, 9, 5, 0, 0, 0, 2, 1));
        assertNull(SmartObjectRegistry.registerTile("s1", SlotKind.BED, 10, 5, 0, 1, 0, 2, 1));
        assertEquals(0, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));

        // 旋转形态 1x2 同理：(5,9) 在内、(5,10) 在外
        assertNotNull(SmartObjectRegistry.registerTile("s1", SlotKind.BED, 5, 9, 0, 0, 0, 1, 2));
        assertNull(SmartObjectRegistry.registerTile("s1", SlotKind.BED, 5, 10, 0, 0, 1, 1, 2));
        assertEquals(0, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));

        // 全部子格在内是健康形态：正常激活
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 3, 3, 0, 0, 0, 2, 1);
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 4, 3, 0, 1, 0, 2, 1);
        assertEquals(1, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));

        // 领地扩张覆盖全部子格后，重扫补齐外侧格即可激活
        SmartObjectRegistry.trimOutsideRects("s1", List.of(new int[]{0, 0, 12, 12}));
        assertNotNull(SmartObjectRegistry.registerTile("s1", SlotKind.BED, 10, 5, 0, 1, 0, 2, 1));
        assertEquals(2, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));
    }

    @Test
    void tileWithinTerritoryAllowsUnsyncedSettlement() {
        // 从未同步过领地（registerTile 直注/既有测试）放行；已同步严格按矩形
        assertTrue(SmartObjectRegistry.tileWithinTerritory(null, 100, 100));
        List<int[]> rects = List.of(new int[]{0, 0, 10, 10});
        assertTrue(SmartObjectRegistry.tileWithinTerritory(rects, 9, 9));
        assertFalse(SmartObjectRegistry.tileWithinTerritory(rects, 10, 5));
        assertFalse(SmartObjectRegistry.tileWithinTerritory(rects, 5, -1));
    }

    @Test
    void advertisedHaulOutSinceStampsFirstAdvertisementAndClearsOnRemoval() {
        SmartZoningPolicy.ContainerFilterRule bufferRule = new SmartZoningPolicy.ContainerFilterRule();
        bufferRule.role = ContainerRole.BUFFER_IN;

        // 首次广播（t=10，有货）打下等待起点
        SmartSlot slot = SmartObjectRegistry.registerContainerSlot(
                "s1", "box_far", 40, 10, 0, 1L, 0, bufferRule, 5, 100.0, 10.0, 10.0);
        assertNotNull(slot);
        assertEquals(10.0, slot.getAdvertisedHaulOutSinceSimTime(), 1.0E-9);

        // 持续广播期间重复注册/刷新（t=50，货变多）不得重置起点，否则拍卖老化永远从 0 起算
        SmartObjectRegistry.registerContainerSlot(
                "s1", "box_far", 40, 10, 0, 1L, 0, bufferRule, 8, 100.0, 16.0, 50.0);
        assertEquals(10.0, slot.getAdvertisedHaulOutSinceSimTime(), 1.0E-9);

        // 货清空撤下广播（t=60）：起点清除
        SmartObjectRegistry.registerContainerSlot(
                "s1", "box_far", 40, 10, 0, 1L, 0, bufferRule, 0, 100.0, 0.0, 60.0);
        assertEquals(-1.0, slot.getAdvertisedHaulOutSinceSimTime(), 1.0E-9);
        assertEquals(-1, slot.getAdvertisedHaulOutListIdx());

        // 再次有货重新广播（t=70）：以新一轮等待重新起算，不继承上一轮
        SmartObjectRegistry.registerContainerSlot(
                "s1", "box_far", 40, 10, 0, 1L, 0, bufferRule, 3, 100.0, 6.0, 70.0);
        assertEquals(70.0, slot.getAdvertisedHaulOutSinceSimTime(), 1.0E-9);

        // t=0 广播是合法起点（0.0），与未广播哨兵 -1 区分
        SmartSlot atZero = SmartObjectRegistry.registerContainerSlot(
                "s1", "box_zero", 41, 10, 0, 1L, 0, bufferRule, 2, 100.0, 4.0, 0.0);
        assertNotNull(atZero);
        assertEquals(0.0, atZero.getAdvertisedHaulOutSinceSimTime(), 1.0E-9);

        // 健康对照：非 BUFFER_IN / 无货不广播，起点保持 -1
        SmartZoningPolicy.ContainerFilterRule storageRule = new SmartZoningPolicy.ContainerFilterRule();
        storageRule.role = ContainerRole.STORAGE;
        SmartSlot storage = SmartObjectRegistry.registerContainerSlot(
                "s1", "box_storage", 42, 10, 0, 1L, 0, storageRule, 5, 100.0, 10.0, 80.0);
        assertNotNull(storage);
        assertEquals(-1.0, storage.getAdvertisedHaulOutSinceSimTime(), 1.0E-9);
    }

    @Test
    void resizedFurnitureAtSameOriginPurgesStaleTileRefs() {
        // 2x2 bed at origin (7, 10), fully loaded and active
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 10, 0, 0, 0, 2, 2);
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 11, 0, 0, 1, 2, 2);
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 8, 10, 0, 1, 0, 2, 2);
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 8, 11, 0, 1, 1, 2, 2);
        assertEquals(1, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));

        // Replaced by a 1x2 bed at the same origin: slotId is unchanged, both tiles load
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 10, 0, 0, 0, 1, 2);
        SmartSlot shrunk = SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 11, 0, 0, 1, 1, 2);
        assertNotNull(shrunk);
        assertTrue(shrunk.isActive());
        assertEquals(0b11L, shrunk.getLoadedMask());

        SmartSlotLease lease = SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.BED, "npc_1", 6.5F, 10.5F, 0, 10.0, 30.0, null);
        assertNotNull(lease);

        // Rescanning/unregistering the old bed's now-empty tiles must not clear the
        // new bed's mask bits (old bit 1 at (8, 10) collides with new bit 1 at (7, 11))
        SmartObjectRegistry.unregisterSquare("s1", 8, 10, 0);
        SmartObjectRegistry.unregisterSquare("s1", 8, 11, 0);
        assertTrue(shrunk.isActive(), "stale 2x2 tile refs must not deactivate the 1x2 bed");
        assertEquals(0b11L, shrunk.getLoadedMask());
        assertEquals(1, SmartObjectRegistry.getActiveCount("s1", SlotKind.BED));
        assertTrue(lease.isValid());

        // Grow back to 2x2 at the same origin: all four tiles load and activate
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 10, 0, 0, 0, 2, 2);
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 7, 11, 0, 0, 1, 2, 2);
        SmartObjectRegistry.registerTile("s1", SlotKind.BED, 8, 10, 0, 1, 0, 2, 2);
        SmartSlot grown = SmartObjectRegistry.registerTile("s1", SlotKind.BED, 8, 11, 0, 1, 1, 2, 2);
        assertNotNull(grown);
        assertTrue(grown.isActive());
        assertEquals(0b1111L, grown.getLoadedMask());

        // Unregistering one real tile deactivates, but only that tile's bit is cleared:
        // tile (8, 10) is still loaded, so bit 1 must survive
        SmartObjectRegistry.unregisterSquare("s1", 7, 11, 0);
        assertFalse(grown.isActive());
        assertEquals(0b1011L, grown.getLoadedMask());
    }

    @Test
    void nonFiniteContainerLeaseInputsAreRejectedWithoutPoisoningReservations() {
        SmartSlot slot = SmartObjectRegistry.registerContainerSlot(
                "s1", "box", 10, 10, 0, 1L, 0, null, 5, 100.0, 10.0, 0.0);
        assertNotNull(slot);

        // NaN/+Inf 入库重量：此前两道比较恒 false 直通，reservedInWeight 变 NaN
        // 且释放后仍 NaN，此后任意重量入库判定恒通过。
        assertNull(SmartObjectRegistry.acquireContainerInLease(
                "s1", "box", "npc_1", Double.NaN, 10.0, 30.0, null));
        assertNull(SmartObjectRegistry.acquireContainerInLease(
                "s1", "box", "npc_1", Double.POSITIVE_INFINITY, 10.0, 30.0, null));
        // 非有限时钟/ttl：此前生成永不到期租约，预留永不回收。
        assertNull(SmartObjectRegistry.acquireContainerInLease(
                "s1", "box", "npc_1", 10.0, Double.NaN, 30.0, null));
        assertNull(SmartObjectRegistry.acquireContainerInLease(
                "s1", "box", "npc_1", 10.0, 10.0, Double.NaN, null));
        assertNull(SmartObjectRegistry.acquireContainerOutLease(
                "s1", "box", "npc_1", 2, 10.0, Double.POSITIVE_INFINITY, null));
        // 有限入参相加溢出 Inf 同样拒绝，且不得留下预留。
        assertNull(SmartObjectRegistry.acquireContainerInLease(
                "s1", "box", "npc_1", 10.0, 1.0E308, 1.0E308, null));
        assertEquals(0.0, slot.getReservedInWeight(), 1.0E-9);
        assertEquals(0, slot.getReservedOutItemCount());
        assertEquals(90.0, slot.getFreeInWeight(), 1.0E-9);

        // 健康对照：正常入库/出库租约与到期回收不变；ttl<=0 无到期语义保留。
        ContainerLease in = SmartObjectRegistry.acquireContainerInLease(
                "s1", "box", "npc_1", 10.0, 10.0, 30.0, null);
        assertNotNull(in);
        assertEquals(10.0, slot.getReservedInWeight(), 1.0E-9);
        assertEquals(80.0, slot.getFreeInWeight(), 1.0E-9);
        SmartObjectRegistry.refreshTimeBasedStates("s1", 41.0);
        assertEquals(0.0, slot.getReservedInWeight(), 1.0E-9);
        ContainerLease noExpiry = SmartObjectRegistry.acquireContainerOutLease(
                "s1", "box", "npc_1", 2, 50.0, 0.0, null);
        assertNotNull(noExpiry);
        SmartObjectRegistry.refreshTimeBasedStates("s1", 10_000.0);
        assertEquals(2, slot.getReservedOutItemCount());
        SmartObjectRegistry.releaseContainerLease(noExpiry);
        assertEquals(0, slot.getReservedOutItemCount());
    }

    @Test
    void nonFiniteCapacityAndUsedWeightFailClosed() {
        SmartSlot nanCap = SmartObjectRegistry.registerContainerSlot(
                "s1", "nan_cap", 10, 10, 0, 1L, 0, null, 5, Double.NaN, 0.0, 0.0);
        assertNotNull(nanCap);
        assertEquals(0.0, nanCap.getFreeInWeight(), 1.0E-9);
        assertNull(SmartObjectRegistry.acquireContainerInLease(
                "s1", "nan_cap", "npc_1", 1.0, 10.0, 30.0, null));

        SmartSlot nanUsed = SmartObjectRegistry.registerContainerSlot(
                "s1", "nan_used", 11, 10, 0, 1L, 0, null, 5, 100.0, Double.NaN, 0.0);
        assertNotNull(nanUsed);
        assertEquals(0.0, nanUsed.getFreeInWeight(), 1.0E-9);

        SmartSlot infBoth = SmartObjectRegistry.registerContainerSlot(
                "s1", "inf_both", 12, 10, 0, 1L, 0, null, 5,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0.0);
        assertNotNull(infBoth);
        assertEquals(0.0, infBoth.getFreeInWeight(), 1.0E-9);

        // 健康对照：+Inf 容量 + 有限已用保留无限容器语义；普通容量不变。
        SmartSlot infCap = SmartObjectRegistry.registerContainerSlot(
                "s1", "inf_cap", 13, 10, 0, 1L, 0, null, 5,
                Double.POSITIVE_INFINITY, 10.0, 0.0);
        assertNotNull(infCap);
        assertEquals(Double.POSITIVE_INFINITY, infCap.getFreeInWeight());
        assertNotNull(SmartObjectRegistry.acquireContainerInLease(
                "s1", "inf_cap", "npc_1", 1_000.0, 10.0, 30.0, null));
    }

    @Test
    void nonFiniteClockAndCooldownMarksDoNotPoisonRegistry() {
        SmartZoningPolicy.ContainerFilterRule bufferRule = new SmartZoningPolicy.ContainerFilterRule();
        bufferRule.role = ContainerRole.BUFFER_IN;
        SmartSlot slot = SmartObjectRegistry.registerContainerSlot(
                "s1", "box", 10, 10, 0, 1L, 0, bufferRule, 5, 100.0, 10.0, Double.NaN);
        assertNotNull(slot);
        // 坏时钟注册：广播起点回退注册表时钟 0，不得写 NaN。
        assertEquals(0.0, slot.getAdvertisedHaulOutSinceSimTime(), 1.0E-9);

        SmartObjectRegistry.setCurrentSimTime(20.0);
        SmartObjectRegistry.setCurrentSimTime(Double.NaN);
        SmartObjectRegistry.setCurrentSimTime(Double.POSITIVE_INFINITY);
        assertEquals(20.0, SmartObjectRegistry.getCurrentSimTime(), 1.0E-9);
        SmartObjectRegistry.refreshTimeBasedStates("s1", Double.NaN);
        assertEquals(20.0, SmartObjectRegistry.getCurrentSimTime(), 1.0E-9);

        // NaN 保护窗/冷却标记此前经 Math.max 永久毒化，后续有限标记也救不回。
        SmartObjectRegistry.markWithdrawnWindow("s1", "box", Double.NaN);
        SmartObjectRegistry.markFullCooldown("s1", "box", Double.POSITIVE_INFINITY);
        assertFalse(slot.isWithdrawnAt(25.0));
        assertFalse(slot.isFullCooldownAt(25.0));
        SmartObjectRegistry.markWithdrawnWindow("s1", "box", 100.0);
        SmartObjectRegistry.markFullCooldown("s1", "box", 90.0);
        assertTrue(slot.isWithdrawnAt(25.0));
        assertTrue(slot.isFullCooldownAt(25.0));
        assertFalse(slot.isWithdrawnAt(101.0));
    }

    @Test
    void nonFiniteSeatLeaseInputsAreRejected() {
        SmartObjectRegistry.registerTile("s1", SlotKind.SEAT, 10, 10, 0, 0, 0, 1, 1);
        // expires NaN 此前使 isOccupiedAt 恒 false，同一座位可被重复申领。
        assertNull(SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_1", 10.0F, 10.0F, 0, Double.NaN, 30.0, null));
        assertNull(SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_1", 10.0F, 10.0F, 0, 10.0, Double.NaN, null));
        assertNull(SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_1", 10.0F, 10.0F, 0, 10.0,
                Double.POSITIVE_INFINITY, null));
        assertNull(SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_1", 10.0F, 10.0F, 0, 1.0E308, 1.0E308, null));

        // 健康对照：正常申领后第二人被挡，ttl<=0 无到期语义保留。
        SmartSlotLease lease = SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_1", 10.0F, 10.0F, 0, 10.0, 0.0, null);
        assertNotNull(lease);
        assertNull(SmartObjectRegistry.acquireNearest(
                "s1", SlotKind.SEAT, "npc_2", 10.0F, 10.0F, 0, 10_000.0, 30.0, null));
    }
}

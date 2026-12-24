package emberroutes.npc.brain;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryOrderManagerTest {

    @BeforeEach
    void cleanOrders() {
        DeliveryOrderManager.reset();
    }

    @AfterEach
    void resetOrders() {
        DeliveryOrderManager.reset();
    }

    @Test
    void terminalOrdersAreRetainedOnlyForRecentFiftyPerSettlement() {
        for (int i = 0; i < 60; i++) {
            String orderId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 1, i);
            assertNotNull(orderId);
            switch (i % 3) {
                case 0 -> DeliveryOrderManager.markCompleted(orderId);
                case 1 -> DeliveryOrderManager.markFallbackPickupOut(orderId);
                default -> assertTrue(DeliveryOrderManager.cancelOrder(orderId));
            }
        }

        List<DeliveryOrderManager.DeliveryOrder> recent = DeliveryOrderManager.listOrders("s1");
        assertEquals(50, recent.size());
        assertEquals("ord_60", recent.get(0).orderId);
        assertEquals("ord_11", recent.get(49).orderId);
        assertNull(DeliveryOrderManager.getOrder("ord_10"));
        assertNotNull(DeliveryOrderManager.getOrder("ord_11"));
        assertTrue(DeliveryOrderManager.getSummary("s1").contains("done=16"));
        assertFalse(DeliveryOrderManager.cancelOrder("ord_1"));
        assertFalse(DeliveryOrderManager.cancelOrder("ord_58"));
    }

    @Test
    void activeOrdersAreNeverPruned() {
        String[] ids = new String[80];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 1, i);
            assertNotNull(ids[i]);
        }
        assertEquals(80, DeliveryOrderManager.getPendingOrders("s1").size());

        for (int i = 0; i < 5; i++) {
            assertTrue(DeliveryOrderManager.markAssigned(ids[i], "npc_" + i));
        }
        for (int i = 5; i < 65; i++) {
            assertTrue(DeliveryOrderManager.cancelOrder(ids[i]));
        }

        for (int i = 0; i < 5; i++) {
            DeliveryOrderManager.DeliveryOrder assigned = DeliveryOrderManager.getOrder(ids[i]);
            assertNotNull(assigned);
            assertEquals(DeliveryOrderManager.OrderStatus.ASSIGNED, assigned.status);
        }
        assertEquals(15, DeliveryOrderManager.getPendingOrders("s1").size());
        assertNull(DeliveryOrderManager.getOrder(ids[5]));
        assertNotNull(DeliveryOrderManager.getOrder(ids[64]));
    }

    @Test
    void terminalRetentionIsIsolatedPerSettlement() {
        for (int i = 0; i < 60; i++) {
            String orderId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 1, i);
            DeliveryOrderManager.markCompleted(orderId);
        }
        for (int i = 0; i < 60; i++) {
            String orderId = DeliveryOrderManager.submitOrder("s2", 0, "Base.Plank", 1, i);
            DeliveryOrderManager.markCompleted(orderId);
        }

        assertEquals(50, DeliveryOrderManager.listOrders("s1").size());
        assertEquals(50, DeliveryOrderManager.listOrders("s2").size());
        assertNotNull(DeliveryOrderManager.getOrder("ord_11"));
        assertNull(DeliveryOrderManager.getOrder("ord_70"));
        assertNotNull(DeliveryOrderManager.getOrder("ord_71"));
    }

    @Test
    void partiallyDeliveredOrderReturnsToPendingAndSurvivesPruning() {
        String orderId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 10, 0.0);
        assertTrue(DeliveryOrderManager.markAssigned(orderId, "npc_1"));
        DeliveryOrderManager.recordDeliveredBatch(orderId, "npc_1", 8, false);
        assertEquals(
                DeliveryOrderManager.OrderStatus.PENDING,
                DeliveryOrderManager.getOrder(orderId).status);

        for (int i = 0; i < 40; i++) {
            String doneId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Bandage", 1, i);
            DeliveryOrderManager.markCompleted(doneId);
        }

        assertNotNull(DeliveryOrderManager.getOrder(orderId));
        assertEquals(1, DeliveryOrderManager.getPendingOrders("s1").size());
        assertTrue(DeliveryOrderManager.markAssigned(orderId, "npc_2"));
        DeliveryOrderManager.recordDeliveredBatch(orderId, "npc_2", 2, false);
        assertEquals(
                DeliveryOrderManager.OrderStatus.COMPLETED,
                DeliveryOrderManager.getOrder(orderId).status);
    }

    @Test
    void terminalOrdersAreAbsorbingAgainstLateSettlement() {
        // COMPLETED: late fallback settlement must not flip it, partial must not count.
        String doneId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 10, 0.0);
        assertTrue(DeliveryOrderManager.markAssigned(doneId, "npc_1"));
        DeliveryOrderManager.recordDeliveredBatch(doneId, "npc_1", 10, false);
        assertEquals(DeliveryOrderManager.OrderStatus.COMPLETED,
                DeliveryOrderManager.getOrder(doneId).status);
        DeliveryOrderManager.recordDeliveredBatch(doneId, "npc_1", 0, true);
        DeliveryOrderManager.markFallbackPickupOut(doneId);
        assertEquals(DeliveryOrderManager.OrderStatus.COMPLETED,
                DeliveryOrderManager.getOrder(doneId).status);
        assertFalse(DeliveryOrderManager.cancelOrder(doneId));

        // FALLBACK_PICKUP_OUT: late handover settlement must not flip it.
        String fallbackId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 2, 0.0);
        DeliveryOrderManager.markFallbackPickupOut(fallbackId);
        DeliveryOrderManager.recordDeliveredBatch(fallbackId, null, 2, false);
        DeliveryOrderManager.markCompleted(fallbackId);
        DeliveryOrderManager.recordPartialProgress(fallbackId, 2);
        assertEquals(DeliveryOrderManager.OrderStatus.FALLBACK_PICKUP_OUT,
                DeliveryOrderManager.getOrder(fallbackId).status);
        assertEquals(0, DeliveryOrderManager.getOrder(fallbackId).deliveredCount);

        // Completed before full delivery: late partial batch must not resurrect to PENDING.
        String earlyId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 10, 0.0);
        DeliveryOrderManager.markCompleted(earlyId);
        DeliveryOrderManager.recordDeliveredBatch(earlyId, null, 3, false);
        DeliveryOrderManager.recordPartialProgress(earlyId, 4);
        assertEquals(DeliveryOrderManager.OrderStatus.COMPLETED,
                DeliveryOrderManager.getOrder(earlyId).status);
        assertEquals(0, DeliveryOrderManager.getOrder(earlyId).deliveredCount);
        assertTrue(DeliveryOrderManager.getPendingOrders("s1").isEmpty());

        // CANCELLED: repeated cancel reports false, late settlement stays ignored.
        String cancelledId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 1, 0.0);
        assertTrue(DeliveryOrderManager.cancelOrder(cancelledId));
        assertFalse(DeliveryOrderManager.cancelOrder(cancelledId));
        DeliveryOrderManager.recordDeliveredBatch(cancelledId, null, 1, false);
        assertEquals(DeliveryOrderManager.OrderStatus.CANCELLED,
                DeliveryOrderManager.getOrder(cancelledId).status);

        // Healthy path unchanged: partial returns to PENDING, final batch completes.
        String healthyId = DeliveryOrderManager.submitOrder("s1", 0, "Base.Plank", 3, 0.0);
        assertTrue(DeliveryOrderManager.markAssigned(healthyId, "npc_2"));
        DeliveryOrderManager.recordPartialProgress(healthyId, 1);
        DeliveryOrderManager.recordDeliveredBatch(healthyId, "npc_2", 1, false);
        assertEquals(DeliveryOrderManager.OrderStatus.PENDING,
                DeliveryOrderManager.getOrder(healthyId).status);
        assertTrue(DeliveryOrderManager.markAssigned(healthyId, "npc_3"));
        DeliveryOrderManager.recordDeliveredBatch(healthyId, "npc_3", 1, false);
        assertEquals(DeliveryOrderManager.OrderStatus.COMPLETED,
                DeliveryOrderManager.getOrder(healthyId).status);
        assertEquals(3, DeliveryOrderManager.getOrder(healthyId).deliveredCount);
    }
}

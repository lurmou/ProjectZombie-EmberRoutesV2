package emberroutes.npc.brain;

import emberroutes.warehouse.ContainerRole;
import emberroutes.warehouse.SmartObjectRegistry;
import emberroutes.warehouse.SmartSlot;
import emberroutes.warehouse.WarehouseFastIndex;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 机械动力式提货配送申请单管理器（纯内存瞬态订单队列，支撑 M3-③ AE2 提货终端与测试入口）：
 * <ul>
 *   <li>跟踪 {@code PENDING -> ASSIGNED -> COMPLETED / FALLBACK_PICKUP_OUT / CANCELLED} 状态机；</li>
 *   <li>若玩家离开据点外扩 15 格、遇丧尸威胁或背包负重满载，动态降级转存据点 {@code PICKUP_OUT} 提货箱并加 60s 保护窗。</li>
 * </ul>
 */
public final class DeliveryOrderManager {
    public static final double PLAYER_OUTSIDE_BUFFER_TILES = 15.0;
    public static final double HANDOVER_RANGE_TILES = 1.40;
    public static final double PICKUP_OUT_PROTECTION_SEC = 60.0;

    public enum OrderStatus {
        PENDING,
        ASSIGNED,
        COMPLETED,
        FALLBACK_PICKUP_OUT,
        CANCELLED
    }

    public static final class DeliveryOrder {
        public final String orderId;
        public final String settlementId;
        public final int playerIndex;
        public final String fullType;
        public final int requestedCount;
        public final double createdSimTime;
        public final String targetPickupOutContainerId;
        public int deliveredCount = 0;
        public OrderStatus status = OrderStatus.PENDING;
        public String assignedNpcId;

        DeliveryOrder(
                String orderId,
                String settlementId,
                int playerIndex,
                String fullType,
                int requestedCount,
                double createdSimTime,
                String targetPickupOutContainerId) {
            this.orderId = orderId;
            this.settlementId = settlementId;
            this.playerIndex = playerIndex;
            this.fullType = fullType;
            this.requestedCount = Math.max(1, requestedCount);
            this.createdSimTime = createdSimTime;
            this.targetPickupOutContainerId = (targetPickupOutContainerId != null && !targetPickupOutContainerId.isBlank())
                    ? targetPickupOutContainerId.trim()
                    : null;
        }

        public int getRemainingCount() {
            return Math.max(0, requestedCount - deliveredCount);
        }
    }

    /** 每据点保留的终态订单上限，与 {@link #listOrders} 的最近 50 条窗口对齐。 */
    private static final int MAX_RETAINED_TERMINAL_ORDERS_PER_SETTLEMENT = 50;

    private static final Map<String, DeliveryOrder> ORDERS_BY_ID = new LinkedHashMap<>();
    private static long nextOrderSeq = 1L;

    private DeliveryOrderManager() {}

    public static synchronized void reset() {
        ORDERS_BY_ID.clear();
        nextOrderSeq = 1L;
    }

    public static synchronized void clearSettlement(String settlementId) {
        if (settlementId == null) {
            return;
        }
        ORDERS_BY_ID.values().removeIf(o -> settlementId.equals(o.settlementId));
    }

    public static synchronized String submitOrder(
            String settlementId, int playerIndex, String fullType, int count, double simTime) {
        return submitOrder(settlementId, playerIndex, fullType, count, simTime, null);
    }

    public static synchronized String submitOrder(
            String settlementId,
            int playerIndex,
            String fullType,
            int count,
            double simTime,
            String targetPickupOutContainerId) {
        if (settlementId == null || settlementId.isBlank() || fullType == null || fullType.isBlank() || count <= 0) {
            return null;
        }
        String orderId = "ord_" + (nextOrderSeq++);
        DeliveryOrder order = new DeliveryOrder(
                orderId, settlementId, playerIndex, fullType, count, simTime, targetPickupOutContainerId);
        ORDERS_BY_ID.put(orderId, order);
        pruneTerminalOrders(settlementId);
        SmartObjectRegistry.markAuctionDirty(settlementId);
        return orderId;
    }

    public static synchronized List<DeliveryOrder> listOrders(String settlementId) {
        if (ORDERS_BY_ID.isEmpty()) {
            return Collections.emptyList();
        }
        List<DeliveryOrder> all = new ArrayList<>();
        for (DeliveryOrder o : ORDERS_BY_ID.values()) {
            if (settlementId == null || settlementId.equals(o.settlementId)) {
                all.add(o);
            }
        }
        if (all.isEmpty()) {
            return Collections.emptyList();
        }
        List<DeliveryOrder> recent = new ArrayList<>(Math.min(50, all.size()));
        for (int i = all.size() - 1; i >= 0 && recent.size() < 50; i--) {
            recent.add(all.get(i));
        }
        return recent;
    }

    public static synchronized boolean cancelOrder(String orderId) {
        DeliveryOrder order = orderId != null ? ORDERS_BY_ID.get(orderId) : null;
        if (order == null) {
            return false;
        }
        if (order.status == OrderStatus.COMPLETED || order.status == OrderStatus.FALLBACK_PICKUP_OUT) {
            return false;
        }
        order.status = OrderStatus.CANCELLED;
        order.assignedNpcId = null;
        pruneTerminalOrders(order.settlementId);
        return true;
    }

    public static synchronized DeliveryOrder getOrder(String orderId) {
        return orderId != null ? ORDERS_BY_ID.get(orderId) : null;
    }

    public static synchronized List<DeliveryOrder> getPendingOrders(String settlementId) {
        if (settlementId == null || ORDERS_BY_ID.isEmpty()) {
            return Collections.emptyList();
        }
        List<DeliveryOrder> out = new ArrayList<>();
        for (DeliveryOrder o : ORDERS_BY_ID.values()) {
            if (settlementId.equals(o.settlementId) && o.status == OrderStatus.PENDING) {
                out.add(o);
            }
        }
        return out;
    }

    public static synchronized boolean markAssigned(String orderId, String npcId) {
        DeliveryOrder o = getOrder(orderId);
        if (o == null || o.status != OrderStatus.PENDING) {
            return false;
        }
        o.status = OrderStatus.ASSIGNED;
        o.assignedNpcId = npcId;
        return true;
    }

    public static synchronized void requeueIfInterrupted(String orderId, String npcId) {
        DeliveryOrder o = getOrder(orderId);
        if (o == null || o.status != OrderStatus.ASSIGNED) {
            return;
        }
        if (npcId == null || npcId.equals(o.assignedNpcId)) {
            o.status = OrderStatus.PENDING;
            o.assignedNpcId = null;
            SmartObjectRegistry.markAuctionDirty(o.settlementId);
        }
    }

    public static synchronized void markCompleted(String orderId) {
        DeliveryOrder o = getOrder(orderId);
        if (o != null && o.status != OrderStatus.CANCELLED) {
            o.status = OrderStatus.COMPLETED;
            pruneTerminalOrders(o.settlementId);
        }
    }

    public static synchronized void markFallbackPickupOut(String orderId) {
        DeliveryOrder o = getOrder(orderId);
        if (o != null && o.status != OrderStatus.CANCELLED) {
            o.status = OrderStatus.FALLBACK_PICKUP_OUT;
            pruneTerminalOrders(o.settlementId);
        }
    }

    /** 累加单趟部分交接件数（防后续降级转存重复计件）。 */
    public static synchronized void recordPartialProgress(String orderId, int deliveredDelta) {
        applyDeliveredDelta(getOrder(orderId), deliveredDelta);
    }

    /**
     * 结算一趟配送（交接给玩家或降级存 {@code PICKUP_OUT}）：
     * 若尚未送齐整单需求，自动置回 {@code PENDING} 并标记 {@code auctionDirty} 驱动后续趟次。
     */
    public static synchronized void recordDeliveredBatch(
            String orderId, String npcId, int deliveredBatchCount, boolean fallbackPickupOut) {
        DeliveryOrder o = getOrder(orderId);
        if (o == null || o.status == OrderStatus.CANCELLED) {
            return;
        }
        applyDeliveredDelta(o, deliveredBatchCount);
        if (o.getRemainingCount() > 0) {
            if (npcId == null || npcId.equals(o.assignedNpcId) || o.assignedNpcId == null) {
                o.status = OrderStatus.PENDING;
                o.assignedNpcId = null;
                SmartObjectRegistry.markAuctionDirty(o.settlementId);
            }
            return;
        }
        o.assignedNpcId = null;
        o.status = fallbackPickupOut ? OrderStatus.FALLBACK_PICKUP_OUT : OrderStatus.COMPLETED;
        pruneTerminalOrders(o.settlementId);
    }

    private static boolean isTerminal(OrderStatus status) {
        return status == OrderStatus.COMPLETED
                || status == OrderStatus.FALLBACK_PICKUP_OUT
                || status == OrderStatus.CANCELLED;
    }

    /**
     * 淘汰该据点超出保留窗口的最旧终态订单，活跃（PENDING/ASSIGNED）订单永不淘汰。
     * 调用方均已持有类锁。保留最近 50 条终态可保证 {@link #listOrders} 窗口内容不变：
     * 窗口内任一终态订单之后至多 49 条更新订单，故必在最近 50 条终态之内。
     */
    private static void pruneTerminalOrders(String settlementId) {
        int terminalCount = 0;
        for (DeliveryOrder o : ORDERS_BY_ID.values()) {
            if (settlementId.equals(o.settlementId) && isTerminal(o.status)) {
                terminalCount++;
            }
        }
        int excess = terminalCount - MAX_RETAINED_TERMINAL_ORDERS_PER_SETTLEMENT;
        if (excess <= 0) {
            return;
        }
        Iterator<DeliveryOrder> it = ORDERS_BY_ID.values().iterator();
        while (excess > 0 && it.hasNext()) {
            DeliveryOrder o = it.next();
            if (settlementId.equals(o.settlementId) && isTerminal(o.status)) {
                it.remove();
                excess--;
            }
        }
    }

    private static void applyDeliveredDelta(DeliveryOrder order, int delta) {
        if (order == null || order.status == OrderStatus.CANCELLED || delta <= 0) {
            return;
        }
        order.deliveredCount = Math.min(order.requestedCount, order.deliveredCount + delta);
    }

    /** 检查提货配送是否必须动态降级转存 {@code PICKUP_OUT} 提货箱（纯数据无引擎角色依赖，支持离线 JUnit）。 */
    public static boolean shouldFallbackToPickupOut(
            String settlementId,
            double playerX,
            double playerY,
            boolean playerValid,
            boolean playerHasRoom,
            boolean threatDetected) {
        if (threatDetected || !playerValid || !playerHasRoom) {
            return true;
        }
        double distFromTerritory = WarehouseFastIndex.distanceToSettlement2D(
                settlementId, playerX, playerY);
        return distFromTerritory > PLAYER_OUTSIDE_BUFFER_TILES;
    }

    /** 按容器 ID 查找据点内可用且容量充足的 {@code PICKUP_OUT} 提货交接箱。 */
    public static SmartSlot findPickupOutSlotById(
            String settlementId, String containerId, double requiredWeight, double simTime) {
        if (settlementId == null || containerId == null || containerId.isBlank()) {
            return null;
        }
        SmartSlot slot = SmartObjectRegistry.getContainerSlot(settlementId, containerId);
        if (slot == null
                || !slot.isActive()
                || slot.getContainerRole() != ContainerRole.PICKUP_OUT
                || slot.isFullCooldownAt(simTime)
                || slot.getFreeInWeight() + 1.0E-4 < requiredWeight) {
            return null;
        }
        return slot;
    }

    /** 寻找据点内最近且容量充足的 {@code PICKUP_OUT} 提货交接箱。 */
    public static SmartSlot findBestPickupOutSlot(
            String settlementId, double requiredWeight, float fromX, float fromY, int fromZ, double simTime) {
        if (settlementId == null) {
            return null;
        }
        List<SmartSlot> containers = SmartObjectRegistry.getActiveContainerSlots(settlementId);
        SmartSlot best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int i = 0, n = containers.size(); i < n; i++) {
            SmartSlot slot = containers.get(i);
            if (!slot.isActive()
                    || slot.getContainerRole() != ContainerRole.PICKUP_OUT
                    || slot.isFullCooldownAt(simTime)
                    || slot.getFreeInWeight() + 1.0E-4 < requiredWeight) {
                continue;
            }
            double dx = slot.originX - fromX;
            double dy = slot.originY - fromY;
            double dz = Math.abs(slot.originZ - fromZ) * 10.0;
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = slot;
            }
        }
        return best;
    }

    public static synchronized String getSummary(String settlementId) {
        int pending = 0;
        int assigned = 0;
        int done = 0;
        int fallback = 0;
        for (DeliveryOrder o : ORDERS_BY_ID.values()) {
            if (settlementId != null && !settlementId.equals(o.settlementId)) {
                continue;
            }
            switch (o.status) {
                case PENDING -> pending++;
                case ASSIGNED -> assigned++;
                case COMPLETED -> done++;
                case FALLBACK_PICKUP_OUT -> fallback++;
                case CANCELLED -> {}
            }
        }
        return String.format("orders(pending=%d,assigned=%d,done=%d,pickupOut=%d)", pending, assigned, done, fallback);
    }
}

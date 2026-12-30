package emberroutes.warehouse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.DrainableComboItem;
import zombie.inventory.types.Food;

/**
 * 智能差异化挑件器与 30s 纯内存物品软预约锁（杜绝多 NPC 争抢同件原件）：
 * <ul>
 *   <li>易腐食物 FEFO：优先挑选未通电冰箱外且最临期（未腐烂）的原件；</li>
 *   <li>工具/武器/消耗品：优先挑选高耐久/高剩余次数原件；</li>
 *   <li>大宗建材/常规物资：就近整批或优先清理零散碎堆。</li>
 * </ul>
 */
public final class SmartItemPicker {
    public static final double DEFAULT_SOFT_LOCK_TTL_SEC = 30.0;
    public static final double NO_DAMAGE_OVERLOAD_RATIO = 1.5;
    public static final double NO_DAMAGE_WEIGHT_MARGIN = 0.05;
    public static final double MAIN_INVENTORY_HARD_CAP = 50.0;

    private static final class SoftLock {
        final int itemKey;
        final String settlementId;
        final String npcId;
        final long token;
        final double expiresSimTime;

        SoftLock(int itemKey, String settlementId, String npcId, long token, double expiresSimTime) {
            this.itemKey = itemKey;
            this.settlementId = settlementId;
            this.npcId = npcId;
            this.token = token;
            this.expiresSimTime = expiresSimTime;
        }
    }

    public record EquippedBagSpec(int bagIndex, double freeCapacity, int weightReduction, double maxItemSize) {}

    public record PlannedLoadAssignment(int candidateIndex, int targetBagIndex) {}

    public record PickedItemRef(
            String settlementId,
            String containerId,
            int x,
            int y,
            int z,
            InventoryItem item,
            int targetBagIndex) {
        public PickedItemRef(
                String settlementId,
                String containerId,
                int x,
                int y,
                int z,
                InventoryItem item) {
            this(settlementId, containerId, x, y, z, item, -1);
        }
    }

    private static final Map<Integer, SoftLock> SOFT_LOCKS = new HashMap<>();
    private static long nextToken = 1L;

    private SmartItemPicker() {}

    public static synchronized void reset() {
        SOFT_LOCKS.clear();
        nextToken = 1L;
    }

    public static synchronized void clearSettlement(String settlementId) {
        if (settlementId == null) {
            return;
        }
        SOFT_LOCKS.values().removeIf(lock -> settlementId.equals(lock.settlementId));
    }

    public static synchronized void purgeExpiredLocks(double simTime) {
        if (SOFT_LOCKS.isEmpty()) {
            return;
        }
        for (Iterator<Map.Entry<Integer, SoftLock>> it = SOFT_LOCKS.entrySet().iterator(); it.hasNext(); ) {
            SoftLock lock = it.next().getValue();
            if (lock.expiresSimTime > 0.0 && simTime >= lock.expiresSimTime) {
                it.remove();
            }
        }
    }

    public static int itemLockKey(InventoryItem item) {
        if (item == null) {
            return 0;
        }
        int id = item.getID();
        return id != 0 ? id : -Math.max(1, Math.abs(System.identityHashCode(item)));
    }

    public static synchronized boolean isItemSoftLockedByOther(int itemKey, String npcId, double simTime) {
        SoftLock lock = SOFT_LOCKS.get(Integer.valueOf(itemKey));
        if (lock == null) {
            return false;
        }
        if (lock.expiresSimTime > 0.0 && simTime >= lock.expiresSimTime) {
            SOFT_LOCKS.remove(Integer.valueOf(itemKey));
            return false;
        }
        return npcId == null || !npcId.equals(lock.npcId);
    }

    public static synchronized boolean acquireItemSoftLock(
            int itemKey,
            String settlementId,
            String npcId,
            double simTime,
            double ttlSec,
            Consumer<Runnable> scopeRegistrar) {
        if (itemKey == 0 || npcId == null) {
            return false;
        }
        if (isItemSoftLockedByOther(itemKey, npcId, simTime)) {
            return false;
        }
        long tok = nextToken++;
        double expires = ttlSec > 0.0 ? (simTime + ttlSec) : 0.0;
        SOFT_LOCKS.put(Integer.valueOf(itemKey), new SoftLock(itemKey, settlementId, npcId, tok, expires));
        if (scopeRegistrar != null) {
            scopeRegistrar.accept(() -> releaseItemSoftLock(itemKey, tok));
        }
        return true;
    }

    public static synchronized void releaseItemSoftLock(int itemKey, long token) {
        SoftLock cur = SOFT_LOCKS.get(Integer.valueOf(itemKey));
        if (cur != null && cur.token == token) {
            SOFT_LOCKS.remove(Integer.valueOf(itemKey));
        }
    }

    public static synchronized int getActiveLockCount() {
        return SOFT_LOCKS.size();
    }

    // ==================== 差异化挑件评分策略（纯数学，支持离线 JUnit） ====================

    /** 易腐食物 FEFO：排除腐烂/烧焦，优先未进通电冰箱及最临期食材。 */
    public static double scorePerishableFood(
            boolean inPoweredFridge, float age, float offAgeMax, boolean rotten, boolean burnt) {
        if (rotten || burnt) {
            return Double.NEGATIVE_INFINITY;
        }
        double fridgeBias = inPoweredFridge ? 0.0 : 1000.0;
        double spoilRatio = Math.max(0.0, age) / Math.max(1.0, offAgeMax);
        return fridgeBias + spoilRatio * 100.0;
    }

    /** 工具/武器/电池消耗品：排除损坏/耗尽，优先高耐久或高剩余次数。 */
    public static double scoreToolOrDrainable(
            int condition, int conditionMax, float currentUsesFloat, boolean isDrainable, boolean broken) {
        if (broken) {
            return Double.NEGATIVE_INFINITY;
        }
        if (isDrainable) {
            if (currentUsesFloat <= 0.0F) {
                return Double.NEGATIVE_INFINITY;
            }
            return currentUsesFloat * 100.0;
        }
        if (conditionMax > 0) {
            if (condition <= 0) {
                return Double.NEGATIVE_INFINITY;
            }
            return ((double) condition / conditionMax) * 100.0;
        }
        return 50.0;
    }

    /** 大宗建材/常规物：就近整批满足优先，次选清理零散碎堆。 */
    public static double scoreBulkMaterial(double distTiles, int stackCountInContainer, int neededCount) {
        double batchBonus = stackCountInContainer >= Math.max(1, neededCount)
                ? 200.0
                : (50.0 / Math.max(1, stackCountInContainer));
        return batchBonus - distTiles * 2.0;
    }

    private record ScoredCandidate(
            String containerId,
            int x,
            int y,
            int z,
            InventoryItem item,
            int lockKey,
            double score) {}

    /** 计算在不触发原版 {@code HEAVY_LOAD > 2}（>= 1.5x）扣血线前的最大有效负重上限（同时受 50.0 硬上限约束）。 */
    public static double computeNoDamageWeightLimit(double maxWeight) {
        if (maxWeight <= 0.0 || !Double.isFinite(maxWeight)) {
            return 0.0;
        }
        return Math.min(
                MAIN_INVENTORY_HARD_CAP,
                Math.max(0.0, maxWeight * NO_DAMAGE_OVERLOAD_RATIO - NO_DAMAGE_WEIGHT_MARGIN));
    }

    /**
     * 只有 +Infinity 是「不限负重」哨兵；-Infinity/NaN 是坏上限，按
     * {@link #computeNoDamageWeightLimit} 的 0 上限口径处理。不要用
     * {@code Double.isInfinite} 判哨兵，它对负无穷同样为真，会把坏上限
     * 反转成无限负重。所有哨兵判定统一走这里，避免各调用点口径漂移。
     */
    public static boolean isUnlimitedCarry(double maxWeight) {
        return maxWeight == Double.POSITIVE_INFINITY;
    }

    private static final class BagWorkState {
        final int bagIndex;
        double freeCap;
        final double weightFactor;
        final double maxItemSize;

        BagWorkState(EquippedBagSpec spec) {
            this.bagIndex = spec.bagIndex();
            this.freeCap = Math.max(0.0, spec.freeCapacity());
            int clampedReduction = Math.max(0, Math.min(100, spec.weightReduction()));
            this.weightFactor = 1.0 - (clampedReduction / 100.0);
            this.maxItemSize = spec.maxItemSize();
        }
    }

    /**
     * 纯数据单趟装包分配求解器：
     * <ul>
     *   <li>若主物品栏在不扣血上限内能直接放下整单，全部归入主物品栏（{@code targetBagIndex = -1}），不塞背包；</li>
     *   <li>否则按背包减重率从高到低优先利用已装备背包（校验 {@code maxItemSize}、背包物理余量、主包瞬时 50 硬上限及折减后有效负重），
     *       余量再补入主物品栏；单件超重时保底允许首件单趟放行避免死锁，但不越 50.0 主包硬上限，
     *       越硬上限的候选跳过继续扫描更轻候选，全部不可行返回空计划。</li>
     * </ul>
     */
    public static List<PlannedLoadAssignment> planCarryAssignments(
            double[] itemWeights,
            int maxCount,
            double currentEffectiveWeight,
            double maxWeight,
            List<EquippedBagSpec> equippedBags) {
        if (itemWeights == null || itemWeights.length == 0 || maxCount <= 0) {
            return Collections.emptyList();
        }
        int limit = Math.min(maxCount, itemWeights.length);
        // 只有 +Infinity 是「不限负重」哨兵（pickItemsForOrder 默认入口传入）；
        // Double.isInfinite 对 -Infinity 同样为真，负无穷是坏上限，必须与 NaN/<=0 一样
        // 落到 computeNoDamageWeightLimit 的 0 上限口径，不能反转成无限负重。
        if (isUnlimitedCarry(maxWeight)) {
            List<PlannedLoadAssignment> unlimited = new ArrayList<>(limit);
            for (int i = 0; i < itemWeights.length && unlimited.size() < maxCount; i++) {
                // 不限负重也不接非有限重量的候选：重量未知/无穷的转移注定被原版拒绝，
                // 跳过它继续扫描后面的有限候选，与有限上限路径的口径一致。
                if (!Double.isFinite(itemWeights[i])) {
                    continue;
                }
                unlimited.add(new PlannedLoadAssignment(i, -1));
            }
            return unlimited;
        }

        double currentEff = Math.max(0.0, currentEffectiveWeight);
        double noDamageLimit = computeNoDamageWeightLimit(maxWeight);
        double sumRaw = 0.0;
        for (int i = 0; i < limit; i++) {
            sumRaw += Math.max(0.05, itemWeights[i]);
        }
        if (currentEff + sumRaw <= noDamageLimit + 1.0E-4
                && currentEff + sumRaw <= MAIN_INVENTORY_HARD_CAP + 1.0E-4) {
            List<PlannedLoadAssignment> mainAll = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                mainAll.add(new PlannedLoadAssignment(i, -1));
            }
            return mainAll;
        }

        List<BagWorkState> bags = Collections.emptyList();
        if (equippedBags != null && !equippedBags.isEmpty()) {
            bags = new ArrayList<>(equippedBags.size());
            for (int i = 0, n = equippedBags.size(); i < n; i++) {
                EquippedBagSpec spec = equippedBags.get(i);
                if (spec != null && spec.freeCapacity() > 0.0) {
                    bags.add(new BagWorkState(spec));
                }
            }
            bags.sort((a, b) -> {
                int cmp = Double.compare(a.weightFactor, b.weightFactor);
                if (cmp != 0) return cmp;
                cmp = Double.compare(b.freeCap, a.freeCap);
                return cmp != 0 ? cmp : Integer.compare(a.bagIndex, b.bagIndex);
            });
        }

        double effUsed = currentEff;
        List<PlannedLoadAssignment> out = new ArrayList<>(limit);
        for (int i = 0; i < itemWeights.length && out.size() < maxCount; i++) {
            double w = Math.max(0.05, itemWeights[i]);
            int chosenBag = -1;
            double addedEff = w;
            boolean assignedToBag = false;

            for (int bi = 0, bn = bags.size(); bi < bn; bi++) {
                BagWorkState b = bags.get(bi);
                if (b.maxItemSize > 0.0 && w > b.maxItemSize + 1.0E-4) {
                    continue;
                }
                if (b.freeCap + 1.0E-4 < w) {
                    continue;
                }
                // 校验原版 ItemContainer.hasRoomFor 把物品放进已装备背包时对主包 50 硬上限的瞬时门槛
                if (effUsed + w > MAIN_INVENTORY_HARD_CAP + 1.0E-4) {
                    continue;
                }
                double effDelta = w * b.weightFactor;
                if (effUsed + effDelta <= noDamageLimit + 1.0E-4) {
                    b.freeCap -= w;
                    chosenBag = b.bagIndex;
                    addedEff = effDelta;
                    assignedToBag = true;
                    break;
                }
            }

            if (assignedToBag) {
                effUsed += addedEff;
                out.add(new PlannedLoadAssignment(i, chosenBag));
                continue;
            }
            if (effUsed + w <= noDamageLimit + 1.0E-4
                    && effUsed + w <= MAIN_INVENTORY_HARD_CAP + 1.0E-4) {
                effUsed += w;
                out.add(new PlannedLoadAssignment(i, -1));
                continue;
            }
            if (out.isEmpty() && effUsed + w <= MAIN_INVENTORY_HARD_CAP + 1.0E-4) {
                // 单件超重保底只放宽不扣血上限，50.0 主包硬上限是原版 hasRoomFor 的物理门槛不可越；
                // 背包物理装得下时优先入包（折减后有效负重更低），与 CarryBudget 首件保底一致。
                int forcedBag = -1;
                for (int bi = 0, bn = bags.size(); bi < bn; bi++) {
                    BagWorkState b = bags.get(bi);
                    if (b.maxItemSize > 0.0 && w > b.maxItemSize + 1.0E-4) {
                        continue;
                    }
                    if (b.freeCap + 1.0E-4 < w) {
                        continue;
                    }
                    forcedBag = b.bagIndex;
                    break;
                }
                out.add(new PlannedLoadAssignment(i, forcedBag));
                break;
            }
            // 首件越硬上限（或重量为 NaN/无穷）时跳过该候选继续扫描，
            // 后面更轻的候选仍可能装得下；全部不可行则返回空计划，不下发注定被原版拒绝的转移。
        }
        return out;
    }

    /**
     * 跨订单共享的流式装包负重预算器（严格遵守原版 {@code HEAVY_LOAD} 不扣血上限与 50.0 主包瞬时硬上限）。
     */
    public static final class CarryBudget {
        private double effUsed;
        private final double noDamageLimit;
        private final boolean unlimited;
        private boolean preferBags;
        private int assignedCount;
        private final List<BagWorkState> bags;

        public CarryBudget(
                double currentEffectiveWeight,
                double maxWeight,
                List<EquippedBagSpec> equippedBags,
                boolean preferBags) {
            this.effUsed = Math.max(0.0, currentEffectiveWeight);
            // 同 planCarryAssignments：只有 +Infinity 是不限负重哨兵，-Infinity 按坏上限处理。
            this.unlimited = isUnlimitedCarry(maxWeight);
            this.noDamageLimit = this.unlimited ? Double.POSITIVE_INFINITY : computeNoDamageWeightLimit(maxWeight);
            this.preferBags = preferBags;
            if (equippedBags != null && !equippedBags.isEmpty()) {
                List<BagWorkState> list = new ArrayList<>(equippedBags.size());
                for (int i = 0, n = equippedBags.size(); i < n; i++) {
                    EquippedBagSpec spec = equippedBags.get(i);
                    if (spec != null && spec.freeCapacity() > 0.0) {
                        list.add(new BagWorkState(spec));
                    }
                }
                list.sort((a, b) -> {
                    int cmp = Double.compare(a.weightFactor, b.weightFactor);
                    if (cmp != 0) return cmp;
                    cmp = Double.compare(b.freeCap, a.freeCap);
                    return cmp != 0 ? cmp : Integer.compare(a.bagIndex, b.bagIndex);
                });
                this.bags = list;
            } else {
                this.bags = Collections.emptyList();
            }
        }

        public void setPreferBags(boolean preferBags) {
            this.preferBags = preferBags;
        }

        /**
         * 仅查询当前预算是否还能装下指定重量的单件物品（不改变预算状态）。
         */
        public boolean canFit(double rawWeight) {
            if (!Double.isFinite(rawWeight)) {
                return false;
            }
            double w = Math.max(0.05, rawWeight);
            if (unlimited) {
                return true;
            }
            if (canFitMain(w) || findFittingBagIndex(w, false) >= 0) {
                return true;
            }
            if (assignedCount == 0 && effUsed + w <= MAIN_INVENTORY_HARD_CAP + 1.0E-4) {
                return true;
            }
            return false;
        }

        /**
         * 尝试为单件物品分配装包容器：返回 {@code -1}（主物品栏）、{@code >= 0}（背包索引），
         * 若本趟负重已满返回 {@code Integer.MIN_VALUE}。
         */
        public int tryAssign(double rawWeight) {
            if (!Double.isFinite(rawWeight)) {
                return Integer.MIN_VALUE;
            }
            double w = Math.max(0.05, rawWeight);
            if (unlimited) {
                assignedCount++;
                return -1;
            }
            if (!preferBags) {
                if (tryAssignMain(w)) {
                    return -1;
                }
                int bagIdx = tryAssignBags(w, false);
                if (bagIdx >= 0) {
                    return bagIdx;
                }
            } else {
                int bagIdx = tryAssignBags(w, false);
                if (bagIdx >= 0) {
                    return bagIdx;
                }
                if (tryAssignMain(w)) {
                    return -1;
                }
            }
            if (assignedCount == 0 && effUsed + w <= MAIN_INVENTORY_HARD_CAP + 1.0E-4) {
                int forcedBagIdx = tryAssignBags(w, true);
                if (forcedBagIdx >= 0) {
                    return forcedBagIdx;
                }
                effUsed += w;
                assignedCount++;
                return -1;
            }
            return Integer.MIN_VALUE;
        }

        private boolean canFitMain(double w) {
            return effUsed + w <= noDamageLimit + 1.0E-4
                    && effUsed + w <= MAIN_INVENTORY_HARD_CAP + 1.0E-4;
        }

        private boolean tryAssignMain(double w) {
            if (canFitMain(w)) {
                effUsed += w;
                assignedCount++;
                return true;
            }
            return false;
        }

        private int findFittingBagIndex(double w, boolean ignoreNoDamageLimit) {
            if (effUsed + w > MAIN_INVENTORY_HARD_CAP + 1.0E-4) {
                return -1;
            }
            for (int bi = 0, bn = bags.size(); bi < bn; bi++) {
                BagWorkState b = bags.get(bi);
                if (b.maxItemSize > 0.0 && w > b.maxItemSize + 1.0E-4) {
                    continue;
                }
                if (b.freeCap + 1.0E-4 < w) {
                    continue;
                }
                double effDelta = w * b.weightFactor;
                if (ignoreNoDamageLimit || effUsed + effDelta <= noDamageLimit + 1.0E-4) {
                    return bi;
                }
            }
            return -1;
        }

        private int tryAssignBags(double w, boolean ignoreNoDamageLimit) {
            int bi = findFittingBagIndex(w, ignoreNoDamageLimit);
            if (bi < 0) {
                return -1;
            }
            BagWorkState b = bags.get(bi);
            b.freeCap -= w;
            effUsed += w * b.weightFactor;
            assignedCount++;
            return b.bagIndex;
        }

        public boolean canFitAnyMinWeight() {
            if (unlimited) {
                return true;
            }
            if (assignedCount == 0) {
                return effUsed + 0.05 <= MAIN_INVENTORY_HARD_CAP + 1.0E-4;
            }
            if (canFitMain(0.05)) {
                return true;
            }
            return findFittingBagIndex(0.05, false) >= 0;
        }

        public double getEffUsed() {
            return effUsed;
        }

        public int getAssignedCount() {
            return assignedCount;
        }
    }

    /**
     * 按差异化挑件策略从 {@link WarehouseFastIndex#getLoadedSourcesByType(String, String)} 挑选真实原件并加 30s 软锁（不限趟次负重上限）。
     */
    public static List<PickedItemRef> pickItemsForOrder(
            String settlementId,
            String fullType,
            int neededCount,
            String npcId,
            float npcX,
            float npcY,
            int npcZ,
            double simTime,
            Consumer<Runnable> scopeRegistrar) {
        return pickItemsForOrder(
                settlementId,
                fullType,
                neededCount,
                npcId,
                npcX,
                npcY,
                npcZ,
                simTime,
                0.0,
                Double.POSITIVE_INFINITY,
                Collections.emptyList(),
                scopeRegistrar);
    }

    /**
     * 按差异化挑件策略挑选真实原件并结合原版 {@code HEAVY_LOAD} 不扣血上限与已装备背包减重率进行装包分配，
     * 超出单趟上限部分保持未锁，留待后续趟次或其余空闲 NPC 并行接手。
     */
    public static List<PickedItemRef> pickItemsForOrder(
            String settlementId,
            String fullType,
            int neededCount,
            String npcId,
            float npcX,
            float npcY,
            int npcZ,
            double simTime,
            double currentEffectiveWeight,
            double maxWeight,
            List<EquippedBagSpec> equippedBags,
            Consumer<Runnable> scopeRegistrar) {
        if (settlementId == null || fullType == null || neededCount <= 0 || npcId == null) {
            return Collections.emptyList();
        }
        purgeExpiredLocks(simTime);

        List<WarehouseFastIndex.LoadedSource> sources =
                WarehouseFastIndex.getLoadedSourcesByType(settlementId, fullType);
        if (sources.isEmpty()) {
            return Collections.emptyList();
        }

        List<ScoredCandidate> candidates = new ArrayList<>();
        for (int si = 0, sn = sources.size(); si < sn; si++) {
            WarehouseFastIndex.LoadedSource src = sources.get(si);
            SmartSlot slot = SmartObjectRegistry.getContainerSlot(settlementId, src.containerId());
            if (slot != null && (slot.getContainerRole() == ContainerRole.PICKUP_OUT
                    || slot.isWithdrawnAt(simTime)
                    || !slot.isActive())) {
                continue;
            }
            WarehouseFastIndex.LiveContainerRef liveRef = WarehouseFastIndex.resolveLiveContainer(src.containerId());
            if (liveRef == null || liveRef.container() == null) {
                continue;
            }
            ItemContainer ic = liveRef.container();
            List<InventoryItem> items = ic.getItems();
            if (items == null || items.isEmpty()) {
                continue;
            }

            boolean powered = ic.isPowered();
            double dist = Math.hypot((src.x() + 0.5) - npcX, (src.y() + 0.5) - npcY)
                    + Math.abs(src.z() - npcZ) * 10.0;

            for (int ii = 0, in = items.size(); ii < in; ii++) {
                InventoryItem item = items.get(ii);
                if (item == null || item.isEquipped() || !fullType.equals(item.getFullType())) {
                    continue;
                }
                int key = itemLockKey(item);
                if (isItemSoftLockedByOther(key, npcId, simTime)) {
                    continue;
                }
                double score = scoreCandidateItem(item, powered, dist, src.count(), neededCount);
                if (!Double.isFinite(score) || score == Double.NEGATIVE_INFINITY) {
                    continue;
                }
                candidates.add(new ScoredCandidate(src.containerId(), src.x(), src.y(), src.z(), item, key, score));
            }
        }

        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }
        candidates.sort((a, b) -> Double.compare(b.score(), a.score()));

        double[] candWeights = new double[candidates.size()];
        for (int i = 0; i < candWeights.length; i++) {
            candWeights[i] = Math.max(0.05, candidates.get(i).item().getUnequippedWeight());
        }
        List<PlannedLoadAssignment> plan = planCarryAssignments(
                candWeights, neededCount, currentEffectiveWeight, maxWeight, equippedBags);
        if (plan.isEmpty()) {
            return Collections.emptyList();
        }

        List<PickedItemRef> picked = new ArrayList<>(plan.size());
        for (int i = 0, n = plan.size(); i < n; i++) {
            PlannedLoadAssignment assignment = plan.get(i);
            ScoredCandidate cand = candidates.get(assignment.candidateIndex());
            if (!acquireItemSoftLock(
                    cand.lockKey(), settlementId, npcId, simTime, DEFAULT_SOFT_LOCK_TTL_SEC, scopeRegistrar)) {
                continue;
            }
            picked.add(new PickedItemRef(
                    settlementId,
                    cand.containerId(),
                    cand.x(),
                    cand.y(),
                    cand.z(),
                    cand.item(),
                    assignment.targetBagIndex()));
        }
        return picked;
    }

    /**
     * 椭圆走廊选箱 + 同趟复用已选停靠箱 + 共享 {@link CarryBudget} 装包的流式挑件入口，
     * 支撑多张同目的地提货单合并一趟批量取送。
     */
    public static synchronized List<PickedItemRef> pickItemsForOrderWithBudget(
            String settlementId,
            String fullType,
            int neededCount,
            String npcId,
            float npcX,
            float npcY,
            int npcZ,
            double destX,
            double destY,
            int destZ,
            Set<String> preferredContainerIds,
            double simTime,
            CarryBudget budget,
            Consumer<Runnable> scopeRegistrar) {
        return pickItemsForOrderWithBudget(
                settlementId,
                fullType,
                neededCount,
                npcId,
                npcX,
                npcY,
                npcZ,
                destX,
                destY,
                destZ,
                preferredContainerIds,
                null,
                simTime,
                budget,
                scopeRegistrar);
    }

    /**
     * 椭圆走廊选箱 + 同趟复用已选停靠箱 + 本趟原件去重（{@code excludedItemKeys}）+ 共享 {@link CarryBudget} 装包的流式挑件入口，
     * 支撑多张同目的地提货单合并一趟批量取送。
     */
    public static synchronized List<PickedItemRef> pickItemsForOrderWithBudget(
            String settlementId,
            String fullType,
            int neededCount,
            String npcId,
            float npcX,
            float npcY,
            int npcZ,
            double destX,
            double destY,
            int destZ,
            Set<String> preferredContainerIds,
            Set<Integer> excludedItemKeys,
            double simTime,
            CarryBudget budget,
            Consumer<Runnable> scopeRegistrar) {
        if (settlementId == null || fullType == null || neededCount <= 0 || npcId == null || budget == null) {
            return Collections.emptyList();
        }
        purgeExpiredLocks(simTime);

        List<WarehouseFastIndex.LoadedSource> sources =
                WarehouseFastIndex.getLoadedSourcesByType(settlementId, fullType);
        if (sources.isEmpty()) {
            return Collections.emptyList();
        }

        List<ScoredCandidate> candidates = new ArrayList<>();
        for (int si = 0, sn = sources.size(); si < sn; si++) {
            WarehouseFastIndex.LoadedSource src = sources.get(si);
            SmartSlot slot = SmartObjectRegistry.getContainerSlot(settlementId, src.containerId());
            if (slot != null && (slot.getContainerRole() == ContainerRole.PICKUP_OUT
                    || slot.isWithdrawnAt(simTime)
                    || !slot.isActive())) {
                continue;
            }
            WarehouseFastIndex.LiveContainerRef liveRef = WarehouseFastIndex.resolveLiveContainer(src.containerId());
            if (liveRef == null || liveRef.container() == null) {
                continue;
            }
            ItemContainer ic = liveRef.container();
            List<InventoryItem> items = ic.getItems();
            if (items == null || items.isEmpty()) {
                continue;
            }

            boolean powered = ic.isPowered();
            double distFromNpc = Math.hypot((src.x() + 0.5) - npcX, (src.y() + 0.5) - npcY)
                    + Math.abs(src.z() - npcZ) * 10.0;
            double distToDest = Math.hypot((src.x() + 0.5) - destX, (src.y() + 0.5) - destY)
                    + Math.abs(src.z() - destZ) * 10.0;
            double corridorDist = (distFromNpc + distToDest) * 0.5;
            boolean alreadyPlannedStop = preferredContainerIds != null && preferredContainerIds.contains(src.containerId());

            for (int ii = 0, in = items.size(); ii < in; ii++) {
                InventoryItem item = items.get(ii);
                if (item == null || item.isEquipped() || !fullType.equals(item.getFullType())) {
                    continue;
                }
                int key = itemLockKey(item);
                if (excludedItemKeys != null && excludedItemKeys.contains(Integer.valueOf(key))) {
                    continue;
                }
                if (isItemSoftLockedByOther(key, npcId, simTime)) {
                    continue;
                }
                double score = scoreCandidateItem(item, powered, corridorDist, src.count(), neededCount);
                if (!Double.isFinite(score) || score == Double.NEGATIVE_INFINITY) {
                    continue;
                }
                if (alreadyPlannedStop) {
                    score += 300.0;
                }
                candidates.add(new ScoredCandidate(src.containerId(), src.x(), src.y(), src.z(), item, key, score));
            }
        }

        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }
        candidates.sort((a, b) -> Double.compare(b.score(), a.score()));

        List<PickedItemRef> picked = new ArrayList<>(Math.min(neededCount, candidates.size()));
        for (int i = 0, n = candidates.size(); i < n && picked.size() < neededCount; i++) {
            ScoredCandidate cand = candidates.get(i);
            double w = Math.max(0.05, cand.item().getUnequippedWeight());
            int targetBagIdx = budget.tryAssign(w);
            if (targetBagIdx == Integer.MIN_VALUE) {
                continue;
            }
            if (!acquireItemSoftLock(
                    cand.lockKey(), settlementId, npcId, simTime, DEFAULT_SOFT_LOCK_TTL_SEC, scopeRegistrar)) {
                continue;
            }
            if (excludedItemKeys != null) {
                excludedItemKeys.add(Integer.valueOf(cand.lockKey()));
            }
            picked.add(new PickedItemRef(
                    settlementId,
                    cand.containerId(),
                    cand.x(),
                    cand.y(),
                    cand.z(),
                    cand.item(),
                    targetBagIdx));
        }
        return picked;
    }

    private static double scoreCandidateItem(
            InventoryItem item, boolean inPoweredContainer, double distTiles, int stackCountInContainer, int neededCount) {
        if (item.isBroken() || item.isBurnt()) {
            return Double.NEGATIVE_INFINITY;
        }
        if (item instanceof Food food) {
            if (food.isRotten()) {
                return Double.NEGATIVE_INFINITY;
            }
            if (food.getOffAgeMax() < 1_000_000_000) {
                return scorePerishableFood(
                        inPoweredContainer, food.getAge(), food.getOffAgeMax(), food.isRotten(), food.isBurnt());
            }
            return scoreBulkMaterial(distTiles, stackCountInContainer, neededCount);
        }
        if (item instanceof DrainableComboItem) {
            return scoreToolOrDrainable(
                    item.getCondition(), item.getConditionMax(), item.getCurrentUsesFloat(), true, item.isBroken());
        }
        String catNode = WarehouseFastIndex.classifyItem(item);
        if ("tools".equals(catNode) || catNode.startsWith("weapons.")) {
            return scoreToolOrDrainable(
                    item.getCondition(), item.getConditionMax(), 1.0F, false, item.isBroken());
        }
        return scoreBulkMaterial(distTiles, stackCountInContainer, neededCount);
    }
}

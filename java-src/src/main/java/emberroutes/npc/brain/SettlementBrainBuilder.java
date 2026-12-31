package emberroutes.npc.brain;

import emberroutes.npc.EmberLocomotionController;
import emberroutes.npc.EmberTargetProjector;
import emberroutes.npc.IsoNPC;
import emberroutes.npc.NpcPostureController;
import emberroutes.npc.brain.NeedsPolicy.UrgentNeed;
import emberroutes.npc.combat.GuardCombatNode;
import emberroutes.npc.combat.EmberSquadDirector;
import emberroutes.npc.combat.SquadCombatNodes;
import emberroutes.warehouse.SmartObjectRegistry;
import emberroutes.warehouse.SmartSlot.SlotKind;
import emberroutes.warehouse.SmartSlot.SmartSlotLease;
import emberroutes.warehouse.WarehouseFastIndex;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import zombie.characters.CharacterStat;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;

/**
 * 构建 {@code BrainMode.SETTLEMENT} 自治据点平民状态树（严格层级优先级序）：
 * <ol>
 *   <li>{@code THREAT_EVADE}（0 帧抢占，经起身屏障逃入 {@code isEnclosed} 安全室）；</li>
 *   <li>{@code SURVIVAL_CRITICAL}（{@code BANDAGE -> EAT -> DRINK -> SLEEP}，真实消耗背包原件与 {@code BedSmartSlot}）；</li>
 *   <li>{@code RETURN_BORROWED_TOOL}（按 {@code ModData.ER_BorrowedFrom} 来源戳自动归还）；</li>
 *   <li>{@code WORK_DUTY}（挂接 {@link WorkDutyProvider}）；</li>
 *   <li>{@code LEISURE_AND_IDLE}（{@code SEAT_REST} 座椅 + {@code TEMP_PROP} + 12s 防抖 / {@code IDLE_STAND} 兜底）。</li>
 * </ol>
 */
public final class SettlementBrainBuilder {
    private SettlementBrainBuilder() {}

    public static StateTreeRunner createRunner(WorkDutyProvider workProvider) {
        WorkDutyProvider work = workProvider != null ? workProvider : WorkDutyProvider.NOOP;

        StateEvaluator rootDangerEval = SettlementDangerField::evaluate;
        StateEvaluator rootNeedsEval = SettlementBrainBuilder::evaluateNeedsAndBorrowedTools;

        StateNode guardCombat = new GuardCombatNode();
        StateNode threatEvade = new ThreatEvadeNode();
        StateNode bandageNode = SelfAidActionNode.forSingleAction(
                "BANDAGE",
                BandageSelfAction::new,
                BandageSelfAction::findBestBandage,
                ctx -> ctx.bleeding && BandageSelfAction.findBestBandage(ctx.npc) != null,
                ctx -> ctx.bleeding && BandageSelfAction.findBestBandage(ctx.npc) != null);
        StateNode eatNode = SelfAidActionNode.forSingleAction(
                "EAT",
                EatFoodAction::new,
                EatFoodAction::findBestEdibleFood,
                ctx -> ctx.urgentNeed == UrgentNeed.EAT && EatFoodAction.findBestEdibleFood(ctx.npc) != null,
                ctx -> ctx.hunger > NeedsPolicy.HUNGER_EXIT && EatFoodAction.findBestEdibleFood(ctx.npc) != null);
        StateNode drinkNode = SelfAidActionNode.forSingleAction(
                "DRINK",
                DrinkWaterAction::new,
                DrinkWaterAction::findCleanWaterContainer,
                ctx -> ctx.urgentNeed == UrgentNeed.DRINK && DrinkWaterAction.findCleanWaterContainer(ctx.npc) != null,
                ctx -> ctx.thirst > NeedsPolicy.THIRST_EXIT && DrinkWaterAction.findCleanWaterContainer(ctx.npc) != null);
        StateNode sleepNode = new SleepSlotNode();

        StateNode survivalBranch = new BranchNode(
                "SURVIVAL_CRITICAL",
                new StateNode[]{bandageNode, eatNode, drinkNode, sleepNode},
                true);

        StateNode returnTool = new ReturnToolNode();
        StateNode workDuty = new WorkDutyNode(work);
        StateNode returnHome = new ReturnToSettlementNode();
        StateNode seatRest = new SeatLeisureNode();
        StateNode idleStand = new IdleStandNode();
        StateNode leisureBranch = new BranchNode(
                "LEISURE_AND_IDLE",
                new StateNode[]{returnHome, seatRest, idleStand},
                false);

        StateNode root = new RootNode(
                "SETTLEMENT",
                new StateNode[]{guardCombat, threatEvade, survivalBranch, returnTool, workDuty, leisureBranch},
                new StateEvaluator[]{rootDangerEval, rootNeedsEval});
        return new StateTreeRunner(root);
    }

    private static void evaluateNeedsAndBorrowedTools(BrainContext ctx) {
        if (ctx.npc == null || ctx.npc.isDead()) {
            ctx.bleeding = false;
            ctx.urgentNeed = UrgentNeed.NONE;
            ctx.hasBorrowedTool = false;
            return;
        }
        IsoNPC npc = ctx.npc;
        if (npc.getStats() != null) {
            ctx.hunger = npc.getStats().get(CharacterStat.HUNGER);
            ctx.thirst = npc.getStats().get(CharacterStat.THIRST);
            ctx.fatigue = npc.getStats().get(CharacterStat.FATIGUE);
            ctx.endurance = npc.getStats().get(CharacterStat.ENDURANCE);
        }
        ctx.bleeding = BandageSelfAction.hasBleedingUnbandagedPart(npc);
        // 欠缺消耗品的需求不参与仲裁：逐项确认可用性后重仲裁，落到次优可执行需求，
        // 而不是选中后清成 NONE 遮蔽后续需求（如无食物时口渴也不喝水）。
        // 只查当前选中需求的消耗品，未选中项不做背包扫描。
        boolean bandageAvailable = true;
        boolean foodAvailable = true;
        boolean waterAvailable = true;
        UrgentNeed need;
        while (true) {
            need = NeedsPolicy.evaluateUrgentNeed(
                    ctx.hunger, ctx.thirst, ctx.fatigue, ctx.bleeding, ctx.working, ctx.urgentNeed,
                    bandageAvailable, foodAvailable, waterAvailable);
            if (need == UrgentNeed.BANDAGE && BandageSelfAction.findBestBandage(npc) == null) {
                bandageAvailable = false;
            } else if (need == UrgentNeed.EAT && EatFoodAction.findBestEdibleFood(npc) == null) {
                foodAvailable = false;
            } else if (need == UrgentNeed.DRINK && DrinkWaterAction.findCleanWaterContainer(npc) == null) {
                waterAvailable = false;
            } else {
                break;
            }
        }
        ctx.urgentNeed = need;

        if (ctx.frameTick % 15L == 0L || ctx.hasBorrowedTool) {
            ctx.hasBorrowedTool = (ReturnToolAction.findBorrowedTool(npc) != null);
        }
    }

    private static void deferStopMove(BrainContext ctx, StateScope scope) {
        scope.defer(() -> {
            if (ctx.npc != null && !ctx.npc.isDead()) {
                ctx.npc.getPosture().clearPendingContinuation(ctx.npc, "QUEUED_MOVE_CLEARED");
                ctx.npc.getLocomotion().stop(ctx.npc);
            }
        });
    }

    private static final class RootNode extends StateNode {
        RootNode(String id, StateNode[] children, StateEvaluator[] evaluators) {
            super(id, children, evaluators, 0.0, false);
        }
    }

    private static final class BranchNode extends StateNode {
        BranchNode(String id, StateNode[] children, boolean preemptive) {
            super(id, children, null, 0.0, preemptive);
        }
    }

    private static final class ThreatEvadeNode extends StateNode {
        private float sentGoalX;
        private float sentGoalY;
        private int sentGoalZ;
        private double lastSelfDefenseShoveSim = -10.0;

        ThreatEvadeNode() {
            super("THREAT_EVADE", null, null, 0.0, true);
        }

        @Override
        public boolean canEnter(BrainContext ctx) {
            return ctx.threatDetected && ctx.hasSafeAnchor;
        }

        @Override
        public boolean canContinue(BrainContext ctx) {
            return ctx.threatDetected;
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            ctx.working = false;
            sentGoalX = Float.NaN;
            sentGoalY = Float.NaN;
            sentGoalZ = Integer.MIN_VALUE;
            issueMoveIfNeeded(ctx);
            deferStopMove(ctx, scope);
        }

        @Override
        public void onTick(BrainContext ctx, StateScope scope, double dtSim) {
            if (!ctx.hasSafeAnchor || ctx.npc == null) {
                return;
            }
            // 平民撤退途中若被丧尸贴脸堵死角（<1.35m），执行一次短促原版推搡自卫脱困，然后继续逃向安全室
            if (ctx.simTime - lastSelfDefenseShoveSim >= 0.90
                    && ctx.npc.CanAttack()
                    && ctx.npc.getMeleeDelay() <= 0.5F
                    && !ctx.npc.isCombatAttackBlocked(ctx.simTime)) {
                EmberSquadDirector.ThreatEntry blocker =
                        SquadCombatNodes.findClosestThreatDist(ctx.npc, 1.35F);
                if (blocker != null) {
                    lastSelfDefenseShoveSim = ctx.simTime;
                    SquadCombatNodes.performQuickDefensiveShove(ctx.npc, blocker, ctx.simTime);
                    sentGoalX = Float.NaN;
                    return;
                }
            }
            float distToGoal = (float) Math.hypot(ctx.safeAnchorX - ctx.npc.getX(), ctx.safeAnchorY - ctx.npc.getY());
            if (distToGoal > 1.1F) {
                double shift = Float.isNaN(sentGoalX) ? 999.0
                        : Math.hypot(ctx.safeAnchorX - sentGoalX, ctx.safeAnchorY - sentGoalY);
                if (shift > 1.5 || sentGoalZ != ctx.safeAnchorZ) {
                    issueMoveIfNeeded(ctx);
                }
            }
        }

        private void issueMoveIfNeeded(BrainContext ctx) {
            if (!ctx.hasSafeAnchor) {
                return;
            }
            sentGoalX = ctx.safeAnchorX;
            sentGoalY = ctx.safeAnchorY;
            sentGoalZ = ctx.safeAnchorZ;
            ctx.requestMoveTo(ctx.safeAnchorX, ctx.safeAnchorY, ctx.safeAnchorZ, true);
        }
    }

    private static boolean canAcquireFurnitureSlot(BrainContext ctx, SlotKind kind) {
        IsoCell cell = IsoWorld.instance != null ? IsoWorld.instance.currentCell : null;
        if (ctx == null || ctx.npc == null || ctx.settlementId == null || cell == null) {
            return false;
        }
        boolean isBed = (kind == SlotKind.BED);
        return SmartObjectRegistry.hasAvailableSlot(
                ctx.settlementId,
                kind,
                ctx.npcId,
                ctx.simTime,
                slot -> {
                    IsoObject obj = SmartObjectRegistry.resolveWorldObject(slot, cell);
                    return obj != null && !ctx.isFurniturePhysicallyOccupied(obj, isBed);
                });
    }

    private static SmartSlotLease acquireFurnitureLease(BrainContext ctx, IsoCell cell, SlotKind kind, double ttlSec) {
        IsoNPC npc = ctx.npc;
        boolean isBed = (kind == SlotKind.BED);
        return SmartObjectRegistry.acquireNearest(
                ctx.settlementId,
                kind,
                ctx.npcId,
                npc.getX(),
                npc.getY(),
                EmberTargetProjector.levelOf(npc.getZ()),
                ctx.simTime,
                ttlSec,
                slot -> {
                    IsoObject obj = SmartObjectRegistry.resolveWorldObject(slot, cell);
                    return obj != null && !ctx.isFurniturePhysicallyOccupied(obj, isBed);
                });
    }

    /** 共享型 {@link SmartSlot} 家具入座/卧睡生命周期基类（绑定逻辑租约、物理占座延迟至 STANDING 释放与失活自愈）。 */
    private abstract static class FurnitureSlotNode extends StateNode {
        private final SlotKind slotKind;
        private final double leaseTtlSec;
        protected SmartSlotLease lease;
        protected boolean postureActivated;
        protected boolean failed;
        protected double enteredSimTime;

        FurnitureSlotNode(String id, SlotKind slotKind, double leaseTtlSec, double minDwellSec, boolean preemptive) {
            super(id, null, null, minDwellSec, preemptive);
            this.slotKind = slotKind;
            this.leaseTtlSec = leaseTtlSec;
        }

        protected abstract boolean issuePostureCommand(IsoNPC npc, IsoObject obj);

        protected abstract boolean checkSlotStillNeeded(BrainContext ctx);

        protected abstract boolean isPostureStateCompatible(NpcPostureController.PostureState state);

        protected void onBeforeRelease(IsoNPC npc) {}

        @Override
        public boolean canContinue(BrainContext ctx) {
            if (ctx.npc == null || failed || lease == null || !lease.isValid()) {
                return false;
            }
            if (postureActivated
                    && (!ctx.npc.getPosture().isActive()
                            || !isPostureStateCompatible(ctx.npc.getPosture().getState()))) {
                return false;
            }
            return checkSlotStillNeeded(ctx);
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            ctx.working = false;
            this.postureActivated = false;
            this.failed = false;
            this.enteredSimTime = ctx.simTime;
            IsoNPC npc = ctx.npc;
            IsoCell cell = IsoWorld.instance != null ? IsoWorld.instance.currentCell : null;
            if (npc == null || cell == null || ctx.settlementId == null) {
                this.failed = true;
                return;
            }
            SmartSlotLease acquired = acquireFurnitureLease(ctx, cell, slotKind, leaseTtlSec);
            if (acquired == null) {
                this.failed = true;
                return;
            }
            this.lease = acquired;

            // LIFO：先释放逻辑租约，再清临时道具并起立（物理占座由 PostureController 保留至 STANDING）
            scope.defer(() -> {
                SmartObjectRegistry.releaseLease(acquired);
                if (this.lease == acquired) {
                    this.lease = null;
                }
            });
            scope.defer(() -> {
                onBeforeRelease(npc);
                if (isPostureStateCompatible(npc.getPosture().getState())) {
                    ctx.requestStandUp(ctx.threatDetected);
                }
            });

            IsoObject worldObj = SmartObjectRegistry.resolveWorldObject(acquired.getSlot(), cell);
            if (worldObj == null || !issuePostureCommand(npc, worldObj)) {
                if (worldObj == null) {
                    SmartObjectRegistry.unregisterSquare(
                            ctx.settlementId,
                            acquired.getSlot().originX,
                            acquired.getSlot().originY,
                            acquired.getSlot().originZ);
                }
                this.failed = true;
            }
        }

        @Override
        public void onTick(BrainContext ctx, StateScope scope, double dtSim) {
            if (ctx.npc != null && ctx.npc.getPosture().isActive()) {
                postureActivated = true;
            }
        }

        @Override
        public void onExit(BrainContext ctx) {
            this.postureActivated = false;
            this.failed = false;
        }
    }

    /** 床铺 SmartSlot 睡眠叶。 */
    private static final class SleepSlotNode extends FurnitureSlotNode {
        SleepSlotNode() {
            super("SLEEP", SlotKind.BED, 120.0, 0.0, true);
        }

        @Override
        public boolean canEnter(BrainContext ctx) {
            return ctx.urgentNeed == UrgentNeed.SLEEP
                    && !failed
                    && canAcquireFurnitureSlot(ctx, SlotKind.BED);
        }

        @Override
        protected boolean issuePostureCommand(IsoNPC npc, IsoObject obj) {
            return npc.getPosture().commandSleepOnBed(npc, obj);
        }

        @Override
        protected boolean checkSlotStillNeeded(BrainContext ctx) {
            return ctx.fatigue > NeedsPolicy.FATIGUE_EXIT;
        }

        @Override
        protected boolean isPostureStateCompatible(NpcPostureController.PostureState state) {
            return switch (state) {
                case APPROACHING_SEAT, ENTERING_SEAT, SEAT_BRIDGE_WAIT, SEATED,
                     APPROACHING_BED, ENTERING_BED, ON_BED_AWAKE, SLEEPING,
                     WAKING_BED, EXITING_BED_TO_SIT -> true;
                default -> false;
            };
        }
    }

    private static final class ReturnToolNode extends StateNode {
        private String sourceContainerKey;
        private int targetX;
        private int targetY;
        private int targetZ;
        private int standX;
        private int standY;
        private boolean hasTarget;
        private boolean moveIssued;
        private BaseAction.ItemLocation targetLoc;
        private BatchContainerTransferAction transferAction;
        /** 暂时性归还失败后的重试冷却（sim 秒）：保留来源戳，冷却期内先做其他工作。 */
        private double retryAfterSim;

        ReturnToolNode() {
            super("RETURN_BORROWED_TOOL", null, null, 0.0, true);
        }

        @Override
        public boolean canEnter(BrainContext ctx) {
            return ctx.hasBorrowedTool && ctx.npc != null && ctx.simTime >= retryAfterSim;
        }

        /** 暂时性失败（容器满/不可达/转移未完成）：保留来源戳，冷却后重试，不清戳放弃归还。 */
        private void deferRetry(BrainContext ctx) {
            retryAfterSim = ctx.simTime + 30.0;
            hasTarget = false;
            ctx.hasBorrowedTool = ctx.npc != null
                    && ReturnToolAction.findBorrowedTool(ctx.npc) != null;
        }

        @Override
        public boolean canContinue(BrainContext ctx) {
            return ctx.hasBorrowedTool && hasTarget && ctx.npc != null;
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            ctx.working = false;
            sourceContainerKey = null;
            moveIssued = false;
            hasTarget = false;
            transferAction = null;
            targetLoc = ReturnToolAction.findBorrowedTool(ctx.npc);
            if (targetLoc == null || !targetLoc.item().hasModData()) {
                ctx.hasBorrowedTool = false;
                return;
            }
            Object raw = targetLoc.item().getModData().rawget(ReturnToolAction.MODDATA_BORROWED_FROM_KEY);
            int[] xyz = (raw instanceof String s) ? ReturnToolAction.parseSourceCoords(s) : null;
            if (xyz == null) {
                targetLoc.item().getModData().rawset(ReturnToolAction.MODDATA_BORROWED_FROM_KEY, null);
                ctx.hasBorrowedTool = false;
                return;
            }
            this.sourceContainerKey = (String) raw;
            targetX = xyz[0];
            targetY = xyz[1];
            targetZ = xyz[2];
            standX = targetX;
            standY = targetY;
            IsoCell cell = IsoWorld.instance != null ? IsoWorld.instance.currentCell : null;
            IsoGridSquare targetSq = cell != null ? cell.getGridSquare(targetX, targetY, targetZ) : null;
            if (targetSq != null && ctx.npc != null) {
                int mask = SmartObjectRegistry.computeStandDirMask(targetSq);
                int[] best = SmartObjectRegistry.pickBestStandTileFromMask(
                        targetX, targetY, mask, ctx.npc.getX(), ctx.npc.getY());
                standX = best[0];
                standY = best[1];
            }
            hasTarget = true;
            scope.defer(() -> {
                if (this.transferAction != null) {
                    this.transferAction.interrupt(ctx, "RETURN_TOOL_EXIT");
                    this.transferAction = null;
                }
                if (ctx.npc != null && !ctx.npc.isDead()) {
                    ctx.npc.getLocomotion().stop(ctx.npc);
                }
            });
        }

        @Override
        public void onTick(BrainContext ctx, StateScope scope, double dtSim) {
            if (!hasTarget || ctx.npc == null) {
                return;
            }
            IsoNPC npc = ctx.npc;
            IsoCell cell = IsoWorld.instance != null ? IsoWorld.instance.currentCell : null;
            IsoGridSquare targetSq = cell != null ? cell.getGridSquare(targetX, targetY, targetZ) : null;
            double distToContainer = Math.hypot((targetX + 0.5) - npc.getX(), (targetY + 0.5) - npc.getY());

            if (this.transferAction != null) {
                if (this.transferAction.isRunning()) {
                    return;
                }
                List<zombie.inventory.InventoryItem> transferred = this.transferAction.getTransferredItems();
                if (!transferred.isEmpty()) {
                    for (int i = 0, n = transferred.size(); i < n; i++) {
                        transferred.get(i).getModData().rawset(ReturnToolAction.MODDATA_BORROWED_FROM_KEY, null);
                    }
                } else if (targetLoc != null) {
                    boolean canDepositDirectly = targetSq != null
                            && SmartObjectRegistry.canReachSquare(npc.getCurrentSquare(), targetSq)
                            && distToContainer <= 1.50;
                    this.transferAction = null;
                    if (canDepositDirectly
                            && ReturnToolAction.tryDepositToSourceSquare(
                                            npc, targetLoc, targetX, targetY, targetZ)
                                    != ReturnToolAction.DepositResult.RETRY_LATER) {
                        ctx.hasBorrowedTool = (ReturnToolAction.findBorrowedTool(npc) != null);
                        hasTarget = ctx.hasBorrowedTool;
                    } else {
                        deferRetry(ctx);
                    }
                    return;
                }
                this.transferAction = null;
                ctx.hasBorrowedTool = (ReturnToolAction.findBorrowedTool(npc) != null);
                hasTarget = ctx.hasBorrowedTool;
                return;
            }

            targetLoc = ReturnToolAction.findBorrowedTool(npc);
            if (targetLoc == null) {
                ctx.hasBorrowedTool = false;
                return;
            }
            int curZ = EmberTargetProjector.levelOf(npc.getZ());
            double distToStand = Math.hypot((standX + 0.5) - npc.getX(), (standY + 0.5) - npc.getY());
            boolean canReach = curZ == targetZ
                    && targetSq != null
                    && SmartObjectRegistry.canReachSquare(npc.getCurrentSquare(), targetSq);
            boolean closeEnough = canReach && (distToContainer <= 1.15
                    || (distToStand <= 0.35 && distToContainer <= 1.50));
            boolean settled = moveIssued
                    && !npc.getLocomotion().isMoving()
                    && !npc.getPosture().isBlockingLocomotion();
            boolean settledReachable = settled
                    && npc.getLocomotion().getStatus() == EmberLocomotionController.Status.ARRIVED
                    && canReach
                    && distToContainer <= 1.50;

            if (closeEnough || settledReachable) {
                npc.getLocomotion().stop(npc);
                String destContainerId = ReturnToolAction.resolveReturnContainerId(
                        sourceContainerKey, targetLoc.item(), targetX, targetY, targetZ);
                if (destContainerId != null) {
                    this.transferAction = new BatchContainerTransferAction(
                            npc,
                            BatchContainerTransferAction.TransferMode.UNLOAD_TO_CONTAINER,
                            destContainerId,
                            -1,
                            List.of(targetLoc.item()),
                            1.0);
                    this.transferAction.start(ctx);
                    return;
                }
                if (ReturnToolAction.tryDepositToSourceSquare(npc, targetLoc, targetX, targetY, targetZ)
                        == ReturnToolAction.DepositResult.RETRY_LATER) {
                    deferRetry(ctx);
                } else {
                    ctx.hasBorrowedTool = (ReturnToolAction.findBorrowedTool(npc) != null);
                    hasTarget = ctx.hasBorrowedTool;
                }
                return;
            }
            if (settled) {
                // 到不了来源格可能是暂时阻挡：保留来源戳冷却重试，不放弃归还
                deferRetry(ctx);
                return;
            }
            if (!moveIssued) {
                moveIssued = true;
                ctx.requestMoveTo(standX + 0.5, standY + 0.5, targetZ, false);
            }
        }
    }

    private static final class WorkDutyNode extends StateNode {
        private final WorkDutyProvider provider;

        WorkDutyNode(WorkDutyProvider provider) {
            super("WORK_DUTY", null, null, 0.0, false);
            this.provider = provider;
        }

        @Override
        public boolean isPreemptive(BrainContext ctx) {
            return provider.isUrgentWork(ctx);
        }

        @Override
        public boolean canEnter(BrainContext ctx) {
            return provider.canEnterWork(ctx);
        }

        @Override
        public boolean canContinue(BrainContext ctx) {
            return provider.canContinueWork(ctx);
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            ctx.working = true;
            scope.defer(() -> ctx.working = false);
            provider.onEnterWork(ctx, scope);
        }

        @Override
        public void onTick(BrainContext ctx, StateScope scope, double dtSim) {
            provider.onTickWork(ctx, scope, dtSim);
        }

        @Override
        public void onExit(BrainContext ctx) {
            ctx.working = false;
            provider.onExitWork(ctx);
        }
    }

    /** 闲暇座椅休息叶：申领 {@code SeatSmartSlot} + 挂载 {@code TEMP_PROP} 视觉道具 + 12s 最短驻留防抖。 */
    private static final class SeatLeisureNode extends FurnitureSlotNode {
        private static final double MIN_DWELL_SEC = 12.0;
        private static final double MAX_SESSION_SEC = 22.0;
        private static final double COOLDOWN_AFTER_EXIT_SEC = 8.0;

        private boolean tempPropEquipped;
        private double cooldownUntilSimTime;

        SeatLeisureNode() {
            super("SEAT_REST", SlotKind.SEAT, 45.0, MIN_DWELL_SEC, false);
        }

        @Override
        public boolean canEnter(BrainContext ctx) {
            if (ctx.npc == null || ctx.settlementId == null || ctx.simTime < cooldownUntilSimTime) {
                return false;
            }
            if (ctx.npc.getLocomotion().isMoving()
                    || ctx.npc.getFollow().isEnabled()
                    || ctx.npc.getPosture().isActive()) {
                return false;
            }
            return canAcquireFurnitureSlot(ctx, SlotKind.SEAT);
        }

        @Override
        protected boolean issuePostureCommand(IsoNPC npc, IsoObject obj) {
            return npc.getPosture().commandSitOnFurniture(npc, obj);
        }

        @Override
        protected boolean checkSlotStillNeeded(BrainContext ctx) {
            return (ctx.simTime - enteredSimTime) < MAX_SESSION_SEC;
        }

        @Override
        protected boolean isPostureStateCompatible(NpcPostureController.PostureState state) {
            return switch (state) {
                case APPROACHING_SEAT, ENTERING_SEAT, SEAT_BRIDGE_WAIT, SEATED -> true;
                default -> false;
            };
        }

        @Override
        protected void onBeforeRelease(IsoNPC npc) {
            TempPropHelper.cleanupAllTempProps(npc);
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            this.tempPropEquipped = false;
            super.onEnter(ctx, scope);
        }

        @Override
        public void onTick(BrainContext ctx, StateScope scope, double dtSim) {
            super.onTick(ctx, scope, dtSim);
            if (ctx.npc == null) {
                return;
            }
            if (!tempPropEquipped
                    && ctx.npc.getPosture().getState() == NpcPostureController.PostureState.SEATED) {
                TempPropHelper.equipTempBookProp(ctx.npc);
                tempPropEquipped = true;
            }
        }

        @Override
        public void onExit(BrainContext ctx) {
            this.cooldownUntilSimTime = ctx.simTime + COOLDOWN_AFTER_EXIT_SEC;
            this.tempPropEquipped = false;
            super.onExit(ctx);
        }
    }

    /** 若 NPC 被指派了所属据点且当前身处领地外（例如切回据点自治模式后），自动经起身屏障步行返回据点。 */
    private static final class ReturnToSettlementNode extends StateNode {
        private String targetSettlementId;
        private int anchorX;
        private int anchorY;
        private double nextRetrySimTime;

        ReturnToSettlementNode() {
            super("RETURN_TO_SETTLEMENT", null, null, 0.0, false);
        }

        @Override
        public boolean canEnter(BrainContext ctx) {
            if (ctx.npc == null || ctx.settlementId == null || ctx.npc.getFollow().isEnabled()) {
                return false;
            }
            int nx = (int) Math.floor(ctx.npc.getX());
            int ny = (int) Math.floor(ctx.npc.getY());
            if (WarehouseFastIndex.containsPoint(ctx.settlementId, nx, ny)) {
                return false;
            }
            return WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId) != null;
        }

        @Override
        public boolean canContinue(BrainContext ctx) {
            return canEnter(ctx);
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            ctx.working = false;
            this.targetSettlementId = ctx.settlementId;
            this.nextRetrySimTime = 0.0;
            int[] anchor = WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId);
            if (anchor == null) {
                return;
            }
            this.anchorX = anchor[0];
            this.anchorY = anchor[1];
            ctx.requestMoveTo(anchorX + 0.5, anchorY + 0.5, 0.0, false);
            deferStopMove(ctx, scope);
        }

        @Override
        public void onTick(BrainContext ctx, StateScope scope, double dtSim) {
            if (ctx.npc == null || ctx.settlementId == null) {
                return;
            }
            if (!ctx.settlementId.equals(this.targetSettlementId)) {
                int[] anchor = WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId);
                if (anchor != null) {
                    this.targetSettlementId = ctx.settlementId;
                    this.anchorX = anchor[0];
                    this.anchorY = anchor[1];
                    ctx.requestMoveTo(anchorX + 0.5, anchorY + 0.5, 0.0, false);
                    this.nextRetrySimTime = ctx.simTime + 2.5;
                }
                return;
            }
            if (!ctx.npc.getLocomotion().isMoving()
                    && !ctx.npc.getPosture().isBlockingLocomotion()
                    && ctx.simTime >= this.nextRetrySimTime) {
                ctx.requestMoveTo(anchorX + 0.5, anchorY + 0.5, 0.0, false);
                this.nextRetrySimTime = ctx.simTime + 3.0;
            }
        }
    }

    private static final class IdleStandNode extends StateNode {
        IdleStandNode() {
            super("IDLE_STAND", null, null, 0.0, false);
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            ctx.working = false;
        }
    }
}

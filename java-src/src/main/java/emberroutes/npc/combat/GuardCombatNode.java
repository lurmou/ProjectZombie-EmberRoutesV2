package emberroutes.npc.combat;

import emberroutes.npc.IsoNPC;
import emberroutes.npc.brain.BrainContext;
import emberroutes.npc.brain.StateNode;
import emberroutes.npc.brain.StateScope;
import emberroutes.warehouse.WarehouseFastIndex;

/**
 * {@code BrainMode.SETTLEMENT} 守卫专属战斗分支节点（{@code GUARD_COMBAT}）：
 * <ul>
 *   <li>仅当 NPC 启用了持久 {@code guardDuty} 且绑定了所属据点时抢占原版平民 {@code THREAT_EVADE}；</li>
 *   <li>子树由 {@code GUARD_RETURN_POST}（18m 硬牵引折返）+ 4 个共用 {@link SquadCombatNodes#createCombatChildLeaves} 组成，0 逻辑重复。</li>
 * </ul>
 */
public final class GuardCombatNode extends StateNode {
    public static final float GUARD_ENGAGE_MARGIN = 12.0F;
    public static final float GUARD_HARD_LEASH = 18.0F;

    private final SquadCombatNodes.CombatSessionState session;

    public GuardCombatNode() {
        this(new SquadCombatNodes.CombatSessionState());
    }

    private GuardCombatNode(SquadCombatNodes.CombatSessionState session) {
        super("GUARD_COMBAT", buildChildren(session), null, 0.25, true);
        this.session = session;
    }

    private static StateNode[] buildChildren(SquadCombatNodes.CombatSessionState session) {
        StateNode[] combatLeaves = SquadCombatNodes.createCombatChildLeaves(session, false);
        StateNode[] all = new StateNode[1 + combatLeaves.length];
        all[0] = new GuardReturnPostLeaf();
        System.arraycopy(combatLeaves, 0, all, 1, combatLeaves.length);
        return all;
    }

    @Override
    public boolean canEnter(BrainContext ctx) {
        if (!ctx.guardDuty || ctx.npc == null || ctx.npc.isDead()) {
            return false;
        }
        if (ctx.settlementId == null || ctx.settlementId.isEmpty()) {
            return false;
        }
        // 据点已被删除/领地为空时 distanceToSettlement2D 返回 Double.MAX_VALUE，
        // 不能把「无据点」误读成「越过牵引绳」：否则守卫永久卡在折返叶，
        // 既不发移动也不交战。无锚点即不进入守卫战斗，交回平民分支。
        if (WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId) == null) {
            return false;
        }
        double distHome = WarehouseFastIndex.distanceToSettlement2D(
                ctx.settlementId, ctx.npc.getX(), ctx.npc.getY());
        if (distHome > GUARD_HARD_LEASH) {
            return true;
        }
        EmberSquadDirector.ThreatEntry threat = SquadCombatNodes.findClosestThreatDist(ctx.npc, 14.0F);
        if (threat == null) {
            return false;
        }
        double threatDist = WarehouseFastIndex.distanceToSettlement2D(ctx.settlementId, threat.x, threat.y);
        return threatDist <= GUARD_ENGAGE_MARGIN;
    }

    @Override
    public boolean canContinue(BrainContext ctx) {
        if (!ctx.guardDuty || ctx.npc == null || ctx.npc.isDead() || ctx.settlementId == null) {
            return false;
        }
        return session.retreatPolicy.isActive() || canEnter(ctx);
    }

    @Override
    public void onEnter(BrainContext ctx, StateScope scope) {
        ctx.working = false;
        session.reset();
        IsoNPC npc = ctx.npc;
        if (npc == null || npc.isDead()) return;
        float[] anchor = anchorCenter(WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId));
        if (anchor != null) {
            ctx.guardAnchorX = anchor[0];
            ctx.guardAnchorY = anchor[1];
            ctx.guardAnchorZ = (int) anchor[2];
        }
        ctx.requestStandUp(true);
        scope.defer(npc.getGaze().suppress("COMBAT"));
        scope.defer(() -> B42CombatRuntime.cleanupNpcCombat(ctx.npc, session));
    }

    /**
     * 据点锚点契约只有 {@code {x, y}}（领地是 2D 矩形，无楼层），
     * 中心点楼层取 0，与 {@code SettlementBrainBuilder} 折返移动的 z=0 一致。
     * 旧代码读 {@code anchor[2]}，守卫每次进入战斗/折返必抛
     * {@code ArrayIndexOutOfBoundsException}。
     *
     * @return {@code {centerX, centerY, z}}，锚点为 null 时返回 null
     */
    static float[] anchorCenter(int[] anchor) {
        if (anchor == null) {
            return null;
        }
        return new float[]{anchor[0] + 0.5F, anchor[1] + 0.5F, 0.0F};
    }

    /**
     * 折返资格：据点必须存在。未知据点的距离是 {@code Double.MAX_VALUE}，
     * 只看距离会把「据点没了」当成「离据点无限远」而永久折返。
     */
    static boolean shouldReturnToPost(boolean settlementKnown, double distHome, boolean alreadyReturning) {
        if (!settlementKnown) {
            return false;
        }
        return distHome > (alreadyReturning ? 3.0 : GUARD_HARD_LEASH);
    }

    /**
     * 折返移动是否需要（重新）下发。{@code requestMoveTo} 每次调用都会取消
     * 上一代异步寻路请求并作废其回调（{@code EmberLocomotionController.moveTo}），
     * 每帧无条件重发会让回调延迟超过一帧的寻路永远落不了地，守卫原地活锁。
     * 口径与 {@code SettlementBrainBuilder} 的回据点节点一致：首次下发、锚点
     * 变化立即下发；其余情况仅在未移动、未被起身屏障排队且到达重试时刻时重发。
     * 异步寻路等待期间 {@code isMoving()} 为真（moveTo 先置 active 再提交请求），
     * 不会被误判为停滞。
     */
    static boolean shouldReissueReturnMove(boolean hasIssued, boolean anchorChanged,
            boolean moving, boolean postureBlocking, double simTime, double nextRetrySimTime) {
        if (!hasIssued || anchorChanged) {
            return true;
        }
        return !moving && !postureBlocking && simTime >= nextRetrySimTime;
    }

    /** 越过 18m 追击牵引绳后立即解除交战折返据点驻地。 */
    private static final class GuardReturnPostLeaf extends StateNode {
        private boolean hasIssued;
        private float issuedAnchorX;
        private float issuedAnchorY;
        private double nextRetrySimTime;

        GuardReturnPostLeaf() {
            super("GUARD_RETURN_POST", null, null, 0.0, true);
        }

        @Override
        public boolean canEnter(BrainContext ctx) {
            if (ctx.npc == null || ctx.settlementId == null) return false;
            return shouldReturnToPost(
                    WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId) != null,
                    WarehouseFastIndex.distanceToSettlement2D(
                            ctx.settlementId, ctx.npc.getX(), ctx.npc.getY()),
                    false);
        }

        @Override
        public boolean canContinue(BrainContext ctx) {
            if (ctx.npc == null || ctx.settlementId == null) return false;
            return shouldReturnToPost(
                    WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId) != null,
                    WarehouseFastIndex.distanceToSettlement2D(
                            ctx.settlementId, ctx.npc.getX(), ctx.npc.getY()),
                    true);
        }

        @Override
        public void onEnter(BrainContext ctx, StateScope scope) {
            this.hasIssued = false;
            this.nextRetrySimTime = 0.0;
            issueReturnMove(ctx, true);
            scope.defer(() -> {
                if (ctx.npc != null && !ctx.npc.isDead()) {
                    ctx.npc.getLocomotion().stop(ctx.npc);
                }
            });
        }

        @Override
        public void onTick(BrainContext ctx, StateScope scope, double dtSim) {
            issueReturnMove(ctx, false);
        }

        private void issueReturnMove(BrainContext ctx, boolean entering) {
            IsoNPC npc = ctx.npc;
            if (npc == null || npc.isDead() || ctx.settlementId == null) return;
            // 脱离交战的副作用每帧保持；只有移动下发需要节流（见 shouldReissueReturnMove）。
            ctx.combatActivityState = "COMBAT";
            npc.clearVirtualAim();
            npc.setIsAiming(false);
            npc.getLocomotion().clearCombatMove(npc);
            float[] anchor = anchorCenter(WarehouseFastIndex.getSettlementAnchorTile(ctx.settlementId));
            if (anchor == null) {
                return;
            }
            ctx.guardAnchorX = anchor[0];
            ctx.guardAnchorY = anchor[1];
            ctx.guardAnchorZ = (int) anchor[2];
            boolean anchorChanged = anchor[0] != this.issuedAnchorX || anchor[1] != this.issuedAnchorY;
            if (!shouldReissueReturnMove(this.hasIssued, anchorChanged,
                    npc.getLocomotion().isMoving(),
                    npc.getPosture().isBlockingLocomotion(),
                    ctx.simTime, this.nextRetrySimTime)) {
                return;
            }
            ctx.requestMoveTo(anchor[0], anchor[1], anchor[2], true);
            this.hasIssued = true;
            this.issuedAnchorX = anchor[0];
            this.issuedAnchorY = anchor[1];
            this.nextRetrySimTime = ctx.simTime + (entering ? 2.5 : 3.0);
        }
    }
}

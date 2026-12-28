package emberroutes.npc.combat;

/**
 * 第 5 号战斗微操内核：{@code HordeRetreatPolicy}（二段尸潮质心撤退状态机）。
 *
 * <ul>
 *   <li>当活跃 {@code HordeCluster}（≥4 只聚类丧尸）进入 {@code < 3.0} 格警戒半径时立即触发撤退；</li>
 *   <li>沿背离质心方向外推 {@code 3.0} 格确立安全退避点（遇到墙体时通过探测回调沿切向/侧翼钳位）；</li>
 *   <li>强制最小驻留 {@code minDwell = 1.35s} 与撤退冷却 {@code cooldown = 4.0s}，杜绝尸潮边缘高频往复抽搐。</li>
 * </ul>
 */
public final class HordeRetreatPolicy {
    public static final float TRIGGER_RADIUS_TILES = 3.0F;
    public static final float RETREAT_DISTANCE_TILES = 3.0F;
    public static final double MIN_DWELL_SIM_SEC = 1.35;
    public static final double COOLDOWN_SIM_SEC = 4.0;

    private final float[] goalScratch = new float[2];
    private boolean active;
    private double enteredAtSimSec;
    private double cooldownUntilSimSec;
    private float targetX;
    private float targetY;

    public boolean isActive() {
        return active;
    }

    public float getTargetX() {
        return targetX;
    }

    public float getTargetY() {
        return targetY;
    }

    public void reset() {
        active = false;
        enteredAtSimSec = 0.0;
        cooldownUntilSimSec = 0.0;
        targetX = 0.0F;
        targetY = 0.0F;
        goalScratch[0] = 0.0F;
        goalScratch[1] = 0.0F;
    }

    /**
     * 非有限输入一律视为未知：NaN 距离平方的比较恒为 false，若只靠
     * {@code distSq >= R*R} 拦截，update 会把 NaN 质心误判为「已在警戒圈内」
     * 触发撤退（wouldTrigger 用 {@code <} 判定却返回 false，两入口口径相反）；
     * NaN/±Inf simTime 写入 enteredAt 后 elapsed 恒为 NaN，最小驻留与超时
     * 退出永不成立，撤退叶 canContinue 恒 true 把 NPC 钉死在撤退态。
     */
    private static boolean finiteInputs(
            float selfX, float selfY, float clusterX, float clusterY, double simTimeSec) {
        return Float.isFinite(selfX)
                && Float.isFinite(selfY)
                && Float.isFinite(clusterX)
                && Float.isFinite(clusterY)
                && Double.isFinite(simTimeSec);
    }

    /** 只读判断当前是否满足进入撤退条件（不修改状态机或冷却时间戳）。 */
    public boolean wouldTrigger(
            float selfX, float selfY, boolean hasCluster, float clusterX, float clusterY, double simTimeSec) {
        if (active) {
            return true;
        }
        if (!hasCluster
                || !finiteInputs(selfX, selfY, clusterX, clusterY, simTimeSec)
                || simTimeSec < cooldownUntilSimSec) {
            return false;
        }
        float dx = selfX - clusterX;
        float dy = selfY - clusterY;
        return dx * dx + dy * dy < TRIGGER_RADIUS_TILES * TRIGGER_RADIUS_TILES;
    }

    /**
     * 每帧更新撤退状态机并返回当前是否应维持撤退动作。
     */
    public boolean update(
            float selfX,
            float selfY,
            int selfZ,
            boolean hasCluster,
            float clusterX,
            float clusterY,
            double simTimeSec,
            EmberSquadDirector.PassabilityProbe probe) {
        return update(selfX, selfY, selfZ, hasCluster, clusterX, clusterY, simTimeSec, probe, null);
    }

    /**
     * 每帧更新撤退状态机（接入导演威胁评价避免退进背后的其余散尸群）。
     */
    public boolean update(
            float selfX,
            float selfY,
            int selfZ,
            boolean hasCluster,
            float clusterX,
            float clusterY,
            double simTimeSec,
            EmberSquadDirector.PassabilityProbe probe,
            EmberSquadDirector director) {
        if (active) {
            if (!Double.isFinite(simTimeSec)) {
                // 时钟未知时维持现状、不写任何时间戳，等有限时钟恢复后正常结算。
                return true;
            }
            if (!Double.isFinite(enteredAtSimSec)) {
                // 防御：进入时刻已被毒化时 elapsed 恒 NaN 永不退出，直接结算冷却。
                active = false;
                cooldownUntilSimSec = simTimeSec + COOLDOWN_SIM_SEC;
                return false;
            }
            double elapsed = simTimeSec - enteredAtSimSec;
            float distToGoalSq = (targetX - selfX) * (targetX - selfX) + (targetY - selfY) * (targetY - selfY);
            float distFromClusterSq = (selfX - clusterX) * (selfX - clusterX) + (selfY - clusterY) * (selfY - clusterY);
            boolean dwellMet = elapsed >= MIN_DWELL_SIM_SEC;
            boolean safeDist = !hasCluster || distFromClusterSq >= (TRIGGER_RADIUS_TILES + 1.4F) * (TRIGGER_RADIUS_TILES + 1.4F);
            boolean arrivedGoal = distToGoalSq <= 0.35F * 0.35F;
            if (dwellMet && (arrivedGoal || safeDist || elapsed >= 3.0)) {
                active = false;
                cooldownUntilSimSec = simTimeSec + COOLDOWN_SIM_SEC;
                return false;
            }
            return true;
        }

        if (!hasCluster
                || !finiteInputs(selfX, selfY, clusterX, clusterY, simTimeSec)
                || simTimeSec < cooldownUntilSimSec) {
            return false;
        }
        float dx = selfX - clusterX;
        float dy = selfY - clusterY;
        float distSq = dx * dx + dy * dy;
        if (distSq >= TRIGGER_RADIUS_TILES * TRIGGER_RADIUS_TILES) {
            return false;
        }

        float dirX;
        float dirY;
        if (distSq > 1.0E-4F) {
            float d = (float) Math.sqrt(distSq);
            dirX = dx / d;
            dirY = dy / d;
        } else {
            dirX = 1.0F;
            dirY = 0.0F;
        }

        CombatLocomotionSolver.pickSafeRetreatGoal(
                selfX, selfY, selfZ, dirX, dirY, RETREAT_DISTANCE_TILES, director, probe, goalScratch);
        // 目标点非有限时 arrivedGoal 恒 false，只能靠超时退出；回退到背离方向直推点。
        this.targetX = Float.isFinite(goalScratch[0]) ? goalScratch[0] : selfX + dirX * RETREAT_DISTANCE_TILES;
        this.targetY = Float.isFinite(goalScratch[1]) ? goalScratch[1] : selfY + dirY * RETREAT_DISTANCE_TILES;
        this.enteredAtSimSec = simTimeSec;
        this.active = true;
        return true;
    }
}

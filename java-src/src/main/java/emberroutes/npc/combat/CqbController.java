package emberroutes.npc.combat;

/**
 * 第 7 号战斗微操内核：{@code CqbController}（室内 CQB 战术肃清、抑近战越线与 {@code 3.0m} 门窗 4 相位切角警戒，零 {@code zombie.*} 依赖）。
 *
 * <ol>
 *   <li>开启 {@code CQBMode} 时优先动用枪械，并通知同队近战收敛贴背避免横穿狭窄门道枪线；</li>
 *   <li>当前无可视现敌时，由 {@code B42CombatRuntime.scanDoorWindowSectors} 扫描 8 方位 {@code 3.0m} 内门窗开口建立警戒方位队列；</li>
 *   <li>以 {@code 210°/s} 角速度在最多 4 个战术相位角间平顺切角架枪戒备。</li>
 * </ol>
 */
public final class CqbController {
    public static final float OPENING_SCAN_RADIUS = 3.0F;
    public static final float SECTOR_SLEW_DEG_PER_SEC = 210.0F;
    public static final int MAX_PHASES = 4;
    public static final double PHASE_DWELL_SIM_SEC = 0.85;

    private final float[] phaseYawsRad = new float[MAX_PHASES];
    private int phaseCount;
    private int phaseCursor;
    private double phaseTimerSec;
    /** 已应用的队员错位顺位与当时的相位数：周期性重扫（750ms）不得反复把游标钉回顺位。 */
    private int memberOffsetRank = -1;
    private int memberOffsetPhaseCount;

    public void reset() {
        phaseCount = 0;
        phaseCursor = 0;
        phaseTimerSec = 0.0;
        memberOffsetRank = -1;
        memberOffsetPhaseCount = 0;
    }

    public int getPhaseCount() {
        return phaseCount;
    }

    public int getPhaseCursor() {
        return phaseCursor;
    }

    /** 显式载入 4 相位角列表（用于脱机 JUnit 与 {@code B42CombatRuntime} 扫描结果）。 */
    public void setSectorYaws(float[] yaws, int count) {
        // count 与数组长度不一致 / 数组为空时按实际可读范围钳制；非有限扇区角
        // 没有方向可言，丢弃该扇区而不是把 NaN 写进相位表毒化后续每帧切角。
        int n = yaws == null ? 0 : Math.max(0, Math.min(Math.min(MAX_PHASES, count), yaws.length));
        int kept = 0;
        for (int i = 0; i < n; i++) {
            if (Float.isFinite(yaws[i])) {
                this.phaseYawsRad[kept++] = yaws[i];
            }
        }
        this.phaseCount = kept;
        n = kept;
        if (this.phaseCursor >= Math.max(1, n)) {
            this.phaseCursor = 0;
        }
    }

    /** 推进 4 相位 CQB 切角状态机，并以 {@code 210°/s} 驱动 {@link NpcVirtualAim} 平滑扫视。 */
    public float stepSectorSweep(
            NpcVirtualAim virtualAim,
            float currentBodyYawRad,
            float selfX,
            float selfY,
            float selfZ,
            float weaponRange,
            double dtSim) {
        if (phaseCount <= 0) {
            seedFallbackCrossSectors(currentBodyYawRad);
        }
        // Math.max(0, NaN) 按 Java 语义仍为 NaN：一次 NaN dt 会把计时器毒成
        // NaN，之后有限 dt 也永不达到驻留阈值、游标永不轮转。未知 dt 按 0 计，
        // 已毒化的计时器先归零自愈；+Infinity 维持原口径（立即轮转一相位）。
        if (!Double.isFinite(phaseTimerSec)) {
            phaseTimerSec = 0.0;
        }
        phaseTimerSec += Double.isNaN(dtSim) ? 0.0 : Math.max(0.0, dtSim);
        if (phaseTimerSec >= PHASE_DWELL_SIM_SEC) {
            phaseTimerSec = 0.0;
            phaseCursor = (phaseCursor + 1) % phaseCount;
        }
        float desiredYaw = phaseYawsRad[phaseCursor];
        if (virtualAim != null) {
            virtualAim.aimAtYaw(
                    currentBodyYawRad,
                    selfX,
                    selfY,
                    selfZ,
                    desiredYaw,
                    Float.isFinite(weaponRange)
                            ? Math.min(6.0F, Math.max(2.5F, weaponRange))
                            : 2.5F,
                    SECTOR_SLEW_DEG_PER_SEC,
                    (float) (Double.isNaN(dtSim) ? 0.01 : Math.max(0.01, dtSim)));
        }
        return desiredYaw;
    }

    /** 室内 CQB 开启时抑制近战随从越过活跃射手站位前方抢刀。 */
    public static boolean isMeleeAdvanceSuppressedByCqb(
            boolean cqbEnabled,
            float npcX,
            float npcY,
            EmberSquadDirector director,
            String selfId,
            int npcZ,
            EmberSquadDirector.PassabilityProbe probe) {
        if (!cqbEnabled || director == null) {
            return false;
        }
        EmberSquadDirector.CorridorAvoidanceResult res = new EmberSquadDirector.CorridorAvoidanceResult();
        director.evaluateCorridorAvoidance(npcX, npcY, npcZ, selfId, 3.5F, probe, res);
        return res.inCorridor;
    }

    public void seedFallbackCrossSectors(float baseYawRad) {
        // 基准角非有限时 normalizeRadians 全表返回 NaN：落 0 基准仍给出有限十字扇区。
        if (!Float.isFinite(baseYawRad)) {
            baseYawRad = 0.0F;
        }
        phaseCount = MAX_PHASES;
        phaseYawsRad[0] = NpcVirtualAim.normalizeRadians(baseYawRad);
        phaseYawsRad[1] = NpcVirtualAim.normalizeRadians(baseYawRad + (float) (Math.PI * 0.25));
        phaseYawsRad[2] = NpcVirtualAim.normalizeRadians(baseYawRad - (float) (Math.PI * 0.25));
        phaseYawsRad[3] = NpcVirtualAim.normalizeRadians(baseYawRad + (float) Math.PI);
        if (phaseCursor >= MAX_PHASES) {
            phaseCursor = 0;
        }
    }

    public static int findSimilarSector(float[] list, int count, float yaw) {
        int n = list == null ? 0 : Math.max(0, Math.min(count, list.length));
        for (int i = 0; i < n; i++) {
            if (Math.abs(NpcVirtualAim.shortestAngleDelta(list[i], yaw)) < Math.toRadians(35.0)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * CQB 模式下按队员顺位错开警戒扇区相位游标，避免多名射手盯死同一开口。
     * 错位只在顺位或相位数变化时应用一次：调用方每 750ms 重扫扇区并重复调用本方法，
     * 若每次都重置游标，0.85s 驻留轮转会被钉回顺位、其余相位永远轮不到。
     */
    public void applyMemberPhaseOffset(int memberRank, int squadCount) {
        int activePhases = Math.max(1, Math.min(MAX_PHASES, phaseCount));
        if (squadCount <= 1 || memberRank < 0) {
            return;
        }
        if (memberRank == memberOffsetRank && activePhases == memberOffsetPhaseCount) {
            return;
        }
        this.phaseCursor = Math.floorMod(memberRank, activePhases);
        this.memberOffsetRank = memberRank;
        this.memberOffsetPhaseCount = activePhases;
    }

    /** 室内 CQB 队形自适应：窄通道/2 格净空以内自动切换纵队（COLUMN），开阔室内大厅展开横排（LINE）。 */
    public static emberroutes.npc.FormationType resolveIndoorFormation(
            boolean cqbEnabled,
            boolean indoor,
            int localTileClearance,
            emberroutes.npc.FormationType configured) {
        emberroutes.npc.FormationType fallback =
                configured != null ? configured : emberroutes.npc.FormationType.WEDGE;
        if (!cqbEnabled || !indoor) {
            return fallback;
        }
        if (localTileClearance <= 2) {
            return emberroutes.npc.FormationType.COLUMN;
        }
        if (localTileClearance >= 4 && fallback == emberroutes.npc.FormationType.COLUMN) {
            return emberroutes.npc.FormationType.LINE;
        }
        return fallback;
    }
}

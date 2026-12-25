package emberroutes.npc;

/**
 * 大脑全局时钟的步长归一（纯函数，无引擎依赖）。
 *
 * <p>{@code brainSimTimeSec} 是全部 NPC 共享的单调时钟：一帧非有限步长写入后，
 * 之后每帧加有限值仍为 NaN/Infinity，{@code ctx.simTime}/{@code ctx.dtSim}、
 * 感知、拍卖与战斗导演的计时比较全部永久失效且无报错。归一必须发生在源头
 * （步长进入累加器之前），不能靠每个消费方各自兜底；已毒化的存量时钟也要自愈。</p>
 *
 * <p>口径：引擎步长有限且为正时原样使用（健康路径逐字不变，含倍速大步长，不钳制）；
 * 引擎缺失/为零/为负/非有限时回退 Lua 步长；Lua 步长非有限或为负按 0（本帧不推进，
 * 保守方向）。动作时钟无 Lua 回退：引擎缺失或非有限按名义帧长，有限值含 0/负
 * 保持原口径（暂停时 0）。</p>
 */
public final class BrainClockMath {

    /** 引擎时钟不可用时的名义帧长，与既有回退口径一致。 */
    public static final double NOMINAL_FRAME_SEC = 1.0 / 60.0;

    private BrainClockMath() {}

    /** 单个步长归一：有限取 max(0, dt)，非有限（NaN/±Infinity）按 0。 */
    public static double sanitizeStepDt(double dt) {
        return Double.isFinite(dt) ? Math.max(0.0, dt) : 0.0;
    }

    /**
     * tickBrains 步长：引擎 {@code getTimeDelta()} 有限且为正时优先，
     * 否则回退 Lua {@code dtSim} 并归一。引擎为 +Infinity 时旧口径
     * {@code delta > 0} 为真会直接放行毒化全局时钟，现改走回退链。
     */
    public static double resolveStepDt(boolean enginePresent, double engineDelta, double luaDt) {
        if (enginePresent && Double.isFinite(engineDelta) && engineDelta > 0.0) {
            return engineDelta;
        }
        return sanitizeStepDt(luaDt);
    }

    /**
     * 推进全局时钟：存量非有限或为负（已被毒化）先重置为 0 再累加，
     * 步长先归一；有限大数相加溢出为 Infinity 时保持原值冻结，
     * 不把时钟写成不可恢复的非有限值。
     */
    public static double advanceSimTime(double current, double stepDt) {
        double base = (Double.isFinite(current) && current > 0.0) ? current : 0.0;
        double next = base + sanitizeStepDt(stepDt);
        return Double.isFinite(next) ? next : base;
    }

    /**
     * BaseAction 动作时钟步长：引擎缺失或步长非有限按名义帧长
     * （旧口径 NaN 经 {@code Math.max(0, NaN)} 原样传入，毒化各动作累加器；
     * +Infinity 使动作计时瞬间到期），有限值保持 max(0, delta)。
     */
    public static double resolveActionDt(boolean enginePresent, double engineDelta) {
        if (!enginePresent || !Double.isFinite(engineDelta)) {
            return NOMINAL_FRAME_SEC;
        }
        return Math.max(0.0, engineDelta);
    }
}

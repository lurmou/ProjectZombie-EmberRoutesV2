package emberroutes.npc.combat;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class CombatMicroKernelsTest {
    @Test
    void staggerPressureChecksBudgetAndSecondarySafetyMargin() {
        int staggeredMask = CombatTargetState.FLAG_VALID
                | CombatTargetState.FLAG_STANDING
                | CombatTargetState.FLAG_STAGGERED;

        // budget = 100 * 0.65 + 50 + 550 = 665ms; required = 665 + 250 = 915ms
        assertEquals(665.0F, StaggerPressure.computeCommitBudgetMs(100.0F), 0.1F);

        // 剩余硬直窗 1800 - 400 = 1400ms > 915ms，且无次级近敌 -> 安全压进白嫖
        assertEquals(
                StaggerPressure.Decision.COMMIT_PRESS,
                StaggerPressure.evaluate(1000L, 1400L, 100.0F, 2200.0F, staggeredMask));

        // 剩余硬直窗仅剩 1800 - 1100 = 700ms <= 915ms -> 保持风筝
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluate(1000L, 2100L, 100.0F, 3000.0F, staggeredMask));

        // 次级站立丧尸 800ms 后抵达 <= 915ms -> 不贪刀
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluate(1000L, 1100L, 100.0F, 800.0F, staggeredMask));
    }

    @Test
    void staggerPressureFailsClosedOnUnknownBudgetThreatOrTimer() {
        int standingStaggered = CombatTargetState.FLAG_VALID
                | CombatTargetState.FLAG_STANDING
                | CombatTargetState.FLAG_STAGGERED;
        int proneStaggered = CombatTargetState.FLAG_VALID
                | CombatTargetState.FLAG_PRONE_OR_CRAWL
                | CombatTargetState.FLAG_STAGGERED;
        int standing = CombatTargetState.FLAG_VALID | CombatTargetState.FLAG_STANDING;

        // 未知贴身成本预算无界，健康输入不变
        assertEquals(Float.POSITIVE_INFINITY, StaggerPressure.computeCommitBudgetMs(Float.NaN));
        assertEquals(600.0F, StaggerPressure.computeCommitBudgetMs(-50.0F), 0.1F);

        // closeMove NaN：窗口已过期也不得因 NaN 比较为假而放行
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluate(1000L, 5000L, Float.NaN, 3000.0F, standingStaggered));
        // closeMove 无穷：倒地目标同样不前压未知距离
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluate(
                        1000L, 1400L, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, proneStaggered));
        // 次级威胁 ETA 未知（NaN）不等于无威胁；无次级威胁的 +Infinity 健康形态仍可压进
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluate(1000L, 1100L, 100.0F, Float.NaN, standingStaggered));
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluate(0L, 1100L, 100.0F, Float.NaN, standing));
        assertEquals(
                StaggerPressure.Decision.COMMIT_PRESS,
                StaggerPressure.evaluate(1000L, 1100L, 100.0F, Float.POSITIVE_INFINITY, standingStaggered));
        // 硬直起始时刻在未来：站立目标剩余窗口未知不前压，倒地目标不受影响
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluate(9000L, 1000L, 100.0F, 3000.0F, standingStaggered));
        assertEquals(
                StaggerPressure.Decision.COMMIT_PRESS,
                StaggerPressure.evaluate(9000L, 1000L, 100.0F, 3000.0F, proneStaggered));
        // 引擎计时 NaN 按未知退回时间戳窗（窗口已过期 -> 不前压；窗口内 -> 健康压进）
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluateWithEngineTimer(
                        Float.NaN, 1000L, 5000L, 100.0F, 3000.0F, standingStaggered));
        assertEquals(
                StaggerPressure.Decision.COMMIT_PRESS,
                StaggerPressure.evaluateWithEngineTimer(
                        Float.NaN, 1000L, 1100L, 100.0F, 3000.0F, standingStaggered));
        // 引擎计时路径同样 fail-closed
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluateWithEngineTimer(
                        1500.0F, 1000L, 1100L, Float.NaN, 3000.0F, standingStaggered));
        assertEquals(
                StaggerPressure.Decision.HOLD_KITE,
                StaggerPressure.evaluateWithEngineTimer(
                        1500.0F, 1000L, 1100L, 100.0F, Float.NaN, standingStaggered));
    }

    @Test
    void combatLocomotionSolverAppliesCooldownPushoutAndWallSlide() {
        EmberSquadDirector dir = new EmberSquadDirector();
        int standing = CombatTargetState.FLAG_VALID | CombatTargetState.FLAG_STANDING;
        int crawler = CombatTargetState.FLAG_VALID
                | CombatTargetState.FLAG_PRONE_OR_CRAWL
                | CombatTargetState.FLAG_CRAWLER;
        dir.upsertManualThreat(99, 10.8F, 10.0F, 0.0F, 0.0F, 0.0F, crawler, 1000L);

        CombatLocomotionSolver.CombatMoveState moveState = new CombatLocomotionSolver.CombatMoveState();
        CombatLocomotionSolver.MoveCommand cmd = new CombatLocomotionSolver.MoveCommand();
        // 攻击冷却期内 + 贴身 0.9 格 + 身侧存在爬行者 + 左侧 x=9.3 处为墙面，观察切向滑移而非撞墙死锁
        EmberSquadDirector.PassabilityProbe leftWall = (x1, y1, x2, y2, z) -> x2 >= 9.3F;
        CombatLocomotionSolver.computeMeleeStep(
                moveState, dir, "npc_1",
                10.0F, 10.0F, 0,
                10.9F, 10.0F, standing,
                10.1F, 10.0F,
                0.70F, 1.05F, 1.40F, 1.80F,
                true, false, 2.60F,
                null, null, 0,
                false, 0.0F, 0.0F, 0.0F,
                null, leftWall, 10.0, 0.05F, cmd);

        assertTrue(cmd.wantMove);
        assertEquals(CombatLocomotionSolver.RadialMode.RETREAT, cmd.radialMode);
        assertTrue(Math.hypot(cmd.dirX, cmd.dirY) > 0.9F);
    }

    @Test
    void hordeRetreatEnforcesMinDwellAndCooldown() {
        HordeRetreatPolicy policy = new HordeRetreatPolicy();
        EmberSquadDirector.PassabilityProbe open = (x1, y1, x2, y2, z) -> true;

        // 群 centroid 在 (10,10)，NPC 在 (12,10) 距离 2.0 < 3.0 -> 触发背离外推至 (15,10)
        assertTrue(policy.update(12.0F, 10.0F, 0, true, 10.0F, 10.0F, 10.0, open));
        assertTrue(policy.isActive());
        assertEquals(15.0F, policy.getTargetX(), 0.05F);
        assertEquals(10.0F, policy.getTargetY(), 0.05F);

        // 未满 1.35s 最小驻留，即使已到达目标也维持撤退状态防抖
        assertTrue(policy.update(15.0F, 10.0F, 0, true, 10.0F, 10.0F, 10.8, open));
        assertTrue(policy.isActive());

        // 满 1.35s 且离开危险区后结束撤退并进入 4.0s 冷却
        assertFalse(policy.update(15.0F, 10.0F, 0, true, 10.0F, 10.0F, 11.4, open));
        assertFalse(policy.isActive());

        // 冷却期 4.0s 内不再复发触发
        assertFalse(policy.update(11.5F, 10.0F, 0, true, 10.0F, 10.0F, 13.0, open));
        assertTrue(policy.update(11.5F, 10.0F, 0, true, 10.0F, 10.0F, 15.5, open));
    }

    @Test
    void hordeRetreatRejectsNonFiniteInputsAndClockPoisoning() {
        EmberSquadDirector.PassabilityProbe open = (x1, y1, x2, y2, z) -> true;
        float nan = Float.NaN;
        float inf = Float.POSITIVE_INFINITY;

        // 非有限质心/自身坐标/时钟：wouldTrigger 与 update 口径一致，一律不触发
        // （修复前 NaN 质心 update 误触发、NaN 时钟写入 enteredAt 后永不退出）。
        float[][] badCoords = {
            {12.0F, 10.0F, nan, 10.0F},
            {12.0F, 10.0F, 10.0F, nan},
            {nan, 10.0F, 10.0F, 10.0F},
            {12.0F, nan, 10.0F, 10.0F},
            {12.0F, 10.0F, inf, 10.0F},
            {12.0F, 10.0F, 10.0F, -inf},
        };
        for (float[] c : badCoords) {
            HordeRetreatPolicy p = new HordeRetreatPolicy();
            assertFalse(p.wouldTrigger(c[0], c[1], true, c[2], c[3], 10.0));
            assertFalse(p.update(c[0], c[1], 0, true, c[2], c[3], 10.0, open));
            assertFalse(p.isActive());
        }
        for (double badTime : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            HordeRetreatPolicy p = new HordeRetreatPolicy();
            assertFalse(p.wouldTrigger(12.0F, 10.0F, true, 10.0F, 10.0F, badTime));
            assertFalse(p.update(12.0F, 10.0F, 0, true, 10.0F, 10.0F, badTime, open));
            assertFalse(p.isActive());
        }

        // 健康对照：有限输入照常触发；撤退中时钟变 NaN 只维持不毒化，
        // 有限时钟恢复后按原 enteredAt 正常退出且冷却有限、可再触发。
        HordeRetreatPolicy policy = new HordeRetreatPolicy();
        assertTrue(policy.wouldTrigger(12.0F, 10.0F, true, 10.0F, 10.0F, 10.0));
        assertTrue(policy.update(12.0F, 10.0F, 0, true, 10.0F, 10.0F, 10.0, open));
        assertTrue(policy.update(15.0F, 10.0F, 0, true, 10.0F, 10.0F, Double.NaN, open));
        assertTrue(policy.isActive());
        assertFalse(policy.update(15.0F, 10.0F, 0, true, 10.0F, 10.0F, 11.4, open));
        assertFalse(policy.isActive());
        assertTrue(policy.update(11.5F, 10.0F, 0, true, 10.0F, 10.0F, 15.5, open));

        // 撤退中质心变 NaN：到达/安全距离判定恒 false，但超时退出仍成立。
        HordeRetreatPolicy timedOut = new HordeRetreatPolicy();
        assertTrue(timedOut.update(12.0F, 10.0F, 0, true, 10.0F, 10.0F, 10.0, open));
        assertFalse(timedOut.update(12.0F, 10.0F, 0, true, nan, 10.0F, 13.1, open));
        assertFalse(timedOut.isActive());
    }

    @Test
    void virtualAimReadinessSafetyConeAndCqbSweep() {
        NpcVirtualAim aim = new NpcVirtualAim();
        // 从 0 rad 转向目标 (+10, 0) 带 y 方向速度 +2 格/s（0.12s 提前量 = +0.24 格）
        aim.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 10.0F, 0.0F, 1.0F, 0.0F, 2.0F, 15.0F, 0.05F);
        assertTrue(aim.isActive());
        assertEquals(0.24F, aim.getDesiredWorldY(), 0.005F);
        assertTrue(aim.getPitchDegrees() > 0.0F);

        // 90° -> 270°/s 阻尼速率：大角度偏差时 0.1s 最大可转不超过 27°
        NpcVirtualAim bigTurn = new NpcVirtualAim();
        bigTurn.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 10.0F, 0.0F, 0.0F, 0.0F, 15.0F, 0.10F);
        assertEquals(27.0F, bigTurn.getAimYawDeg(), 0.2F);

        // 友军在 ±12° 安全锥内阻塞开火；偏开后放行
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F,
                new float[]{4.0F}, new float[]{0.3F}, 1));
        assertFalse(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F,
                new float[]{4.0F}, new float[]{2.5F}, 1));

        // 急迫度开火阈值：贴脸 2 格时 aimingDelay=6 可立刻甩枪；8 格远距要求更充分缩圈
        assertTrue(AiAimingReadiness.isAimReady(6.0F, 0.0F, 4.0F, 2.0F, 12.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(6.0F, 0.0F, 4.0F, 10.0F, 12.0F, false));

        // 俯仰角恒在 (-90, 90) 内：近距离跨一层/两层不得越过垂直方向，
        // 同层为 0，远距离与旧口径近似一致（健康对照）。
        NpcVirtualAim upClose = new NpcVirtualAim();
        upClose.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 1.0F, 0.0F, 0.0F, 12.0F, 0.05F);
        assertEquals(67.79F, upClose.getPitchDegrees(), 0.05F);
        NpcVirtualAim downClose = new NpcVirtualAim();
        downClose.aimAtTarget(0.0F, 0.0F, 0.0F, 1.0F, 1.0F, 0.0F, 0.0F, 0.0F, 0.0F, 12.0F, 0.05F);
        assertEquals(-67.79F, downClose.getPitchDegrees(), 0.05F);
        NpcVirtualAim upTwo = new NpcVirtualAim();
        upTwo.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 2.0F, 0.0F, 0.0F, 12.0F, 0.05F);
        assertEquals(78.46F, upTwo.getPitchDegrees(), 0.05F);
        NpcVirtualAim level = new NpcVirtualAim();
        level.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 3.0F, 0.0F, 0.0F, 0.0F, 0.0F, 12.0F, 0.05F);
        assertEquals(0.0F, level.getPitchDegrees(), 0.001F);
        NpcVirtualAim far = new NpcVirtualAim();
        far.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 10.0F, 0.0F, 1.0F, 0.0F, 0.0F, 12.0F, 0.05F);
        assertEquals(13.76F, far.getPitchDegrees(), 0.05F);

        // CQB 4 相位 210°/s 切角推进
        CqbController cqb = new CqbController();
        cqb.setSectorYaws(new float[]{0.0F, 1.0F, 2.0F, -1.5F}, 4);
        NpcVirtualAim cqbAim = new NpcVirtualAim();
        cqb.stepSectorSweep(cqbAim, 0.0F, 0.0F, 0.0F, 0.0F, 8.0F, 0.90);
        assertEquals(1, cqb.getPhaseCursor());
    }

    @Test
    void cqbMemberOffsetAppliesOnceNotOnEveryRescan() {
        // 健康形态：首次按顺位错位（rank 1 -> 相位 1）。
        CqbController cqb = new CqbController();
        cqb.setSectorYaws(new float[]{0.0F, 1.0F, 2.0F, -1.5F}, 4);
        cqb.applyMemberPhaseOffset(1, 3);
        assertEquals(1, cqb.getPhaseCursor());

        // 驻留到期轮转到相位 2 后，750ms 重扫的重复调用不得把游标钉回顺位 1，
        // 否则相位 0/3 永远轮不到（旧逻辑 60s 内只在 1/2 间振荡）。
        cqb.stepSectorSweep(null, 0.0F, 0.0F, 0.0F, 0.0F, 8.0F, 0.90);
        assertEquals(2, cqb.getPhaseCursor());
        cqb.applyMemberPhaseOffset(1, 3);
        assertEquals(2, cqb.getPhaseCursor());
        cqb.stepSectorSweep(null, 0.0F, 0.0F, 0.0F, 0.0F, 8.0F, 0.90);
        cqb.applyMemberPhaseOffset(1, 3);
        assertEquals(3, cqb.getPhaseCursor());

        // 顺位变化时重新错位；单人/负顺位不改游标（健康对照）。
        cqb.applyMemberPhaseOffset(6, 3);
        assertEquals(2, cqb.getPhaseCursor());
        cqb.applyMemberPhaseOffset(0, 1);
        assertEquals(2, cqb.getPhaseCursor());
        cqb.applyMemberPhaseOffset(-1, 3);
        assertEquals(2, cqb.getPhaseCursor());

        // 相位数变化时重新错位：4 -> 2 相位，rank 6 落到相位 0。
        cqb.setSectorYaws(new float[]{0.0F, 1.0F}, 2);
        cqb.applyMemberPhaseOffset(6, 3);
        assertEquals(0, cqb.getPhaseCursor());

        // reset 后同一顺位可再次应用（不被旧记录挡住）。
        cqb.reset();
        cqb.setSectorYaws(new float[]{0.0F, 1.0F, 2.0F, -1.5F}, 4);
        cqb.applyMemberPhaseOffset(6, 3);
        assertEquals(2, cqb.getPhaseCursor());
    }

    @Test
    void cqbUnknownInputsDoNotPoisonSweepState() {
        // 健康对照：有限扇区与有限 dt 行为不变。
        CqbController healthy = new CqbController();
        healthy.setSectorYaws(new float[]{0.0F, 1.0F, 2.0F, -1.5F}, 4);
        assertEquals(4, healthy.getPhaseCount());
        healthy.stepSectorSweep(null, 0.0F, 0.0F, 0.0F, 0.0F, 8.0F, 0.90);
        assertEquals(1, healthy.getPhaseCursor());

        // 一次 NaN dt 不得毒化计时器：之后有限 dt 仍能轮转。
        CqbController cqb = new CqbController();
        cqb.setSectorYaws(new float[]{0.0F, 1.0F, 2.0F, -1.5F}, 4);
        cqb.stepSectorSweep(null, 0.0F, 0.0F, 0.0F, 0.0F, Float.NaN, Double.NaN);
        assertEquals(0, cqb.getPhaseCursor());
        cqb.stepSectorSweep(null, 0.0F, 0.0F, 0.0F, 0.0F, 8.0F, 0.90);
        assertEquals(1, cqb.getPhaseCursor());

        // 非有限扇区角丢弃、count 超数组长度钳制、null 数组按空处理。
        CqbController filtered = new CqbController();
        filtered.setSectorYaws(
                new float[]{0.0F, Float.NaN, Float.POSITIVE_INFINITY, 1.0F}, 99);
        assertEquals(2, filtered.getPhaseCount());
        assertEquals(0.0F, filtered.stepSectorSweep(null, 0.0F, 0.0F, 0.0F, 0.0F, 8.0F, 0.0), 0.001F);
        filtered.setSectorYaws(null, 4);
        assertEquals(0, filtered.getPhaseCount());

        // 基准角非有限时十字扇区仍有限；findSimilarSector 钳制 count。
        CqbController seeded = new CqbController();
        float yaw = seeded.stepSectorSweep(
                null, Float.NaN, 0.0F, 0.0F, 0.0F, 8.0F, 0.0);
        assertTrue(Float.isFinite(yaw));
        assertEquals(-1, CqbController.findSimilarSector(null, 4, 0.0F));
        assertEquals(0, CqbController.findSimilarSector(new float[]{0.1F}, 99, 0.0F));
    }

    @Test
    void virtualAimNormalizeTerminatesOnNonFiniteAndDtNanDoesNotPoisonYaw() {
        // 非有限角没有余数：返回 NaN 而不是 while 逐圈减 2π 永不退出（旧逻辑主线程挂死）
        assertTrue(Float.isNaN(NpcVirtualAim.normalizeRadians(Float.POSITIVE_INFINITY)));
        assertTrue(Float.isNaN(NpcVirtualAim.normalizeRadians(Float.NEGATIVE_INFINITY)));
        assertTrue(Float.isNaN(NpcVirtualAim.normalizeRadians(Float.NaN)));
        assertTrue(Float.isNaN(NpcVirtualAim.shortestAngleDelta(Float.POSITIVE_INFINITY, 0.0F)));
        assertTrue(Float.isNaN(NpcVirtualAim.shortestAngleDelta(0.0F, Float.NEGATIVE_INFINITY)));

        // 大有限角一步归一到 [-π, π]；健康小角与整圈逐位/近似不变（健康对照）
        float big = NpcVirtualAim.normalizeRadians(1.0E7F);
        assertTrue(big >= -(float) Math.PI && big <= (float) Math.PI);
        assertEquals(0.5F, NpcVirtualAim.normalizeRadians(0.5F), 0.0F);
        assertEquals(-0.5F, NpcVirtualAim.normalizeRadians(-0.5F), 0.0F);
        assertEquals(0.0F, NpcVirtualAim.normalizeRadians((float) (Math.PI * 2.0)), 1.0E-6F);
        // 奇数 π 边界 ±π 为等价角，符号取决于 float 表示，只断言绝对值
        assertEquals((float) Math.PI, Math.abs(NpcVirtualAim.normalizeRadians((float) (Math.PI * 3.0))), 1.0E-6F);
        assertEquals((float) Math.PI, Math.abs(NpcVirtualAim.normalizeRadians((float) (-Math.PI * 3.0))), 1.0E-6F);

        // dtSec=NaN 按下限 0.004 推进一小步，瞄向/误差保持有限，下一健康帧继续转（旧逻辑毒成 NaN 不自愈）
        NpcVirtualAim nanDt = new NpcVirtualAim();
        nanDt.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 10.0F, 0.0F, 0.0F, 0.0F, 15.0F, Float.NaN);
        assertTrue(Float.isFinite(nanDt.getAimYawRad()));
        assertTrue(nanDt.getAimYawDeg() > 0.0F && nanDt.getAimYawDeg() < 2.0F);
        assertTrue(Float.isFinite(nanDt.getErrorDegrees()));
        float afterNan = nanDt.getAimYawDeg();
        nanDt.aimAtTarget(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 10.0F, 0.0F, 0.0F, 0.0F, 15.0F, 0.05F);
        assertTrue(nanDt.getAimYawDeg() > afterNan);

        // 目标与自身重合且身体朝向非有限：不挂死、不写 NaN，落有限瞄向
        NpcVirtualAim infBody = new NpcVirtualAim();
        infBody.aimAtTarget(
                Float.POSITIVE_INFINITY, 5.0F, 5.0F, 0.0F, 5.0F, 5.0F, 0.0F, 0.0F, 0.0F, 15.0F, 0.05F);
        assertTrue(Float.isFinite(infBody.getAimYawRad()));
        assertTrue(Float.isFinite(infBody.getErrorDegrees()));

        // 自身坐标非有限：整帧忽略，不激活、不产 NaN 世界坐标
        NpcVirtualAim nanSelf = new NpcVirtualAim();
        nanSelf.aimAtTarget(0.0F, Float.NaN, 0.0F, 0.0F, 10.0F, 0.0F, 0.0F, 0.0F, 0.0F, 15.0F, 0.05F);
        assertFalse(nanSelf.isActive());
    }

    @Test
    void aimReadinessAndFriendlyConeFailClosedOnUnknownInputs() {
        // 健康对照：就绪/后坐阻塞/贴脸甩枪/远距未缩圈口径不变
        assertTrue(AiAimingReadiness.isAimReady(1.0F, 0.0F, 2.0F, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 1.5F, 2.0F, 8.0F, 14.0F, false));
        assertTrue(AiAimingReadiness.isAimReady(6.0F, 0.0F, 4.0F, 2.0F, 12.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(6.0F, 0.0F, 4.0F, 10.0F, 12.0F, false));
        // 有限负延迟（衰减过零）与零距离保持原口径
        assertTrue(AiAimingReadiness.isAimReady(-1.0F, -1.0F, 0.0F, 0.0F, 14.0F, false));

        // 未知输入一律不就绪：旧判定下 NaN 延迟两门全放行、NaN 射程落 0.5 回退、
        // +Infinity/负距离、负角误差、NaN 移动时长（跳过收紧）都能判就绪
        assertFalse(AiAimingReadiness.isAimReady(Float.NaN, 0.0F, 2.0F, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, Float.NaN, 2.0F, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 0.0F, Float.NaN, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 0.0F, -5.0F, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(0.0F, 0.0F, 0.0F, Float.NaN, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(
                0.0F, 0.0F, 0.0F, Float.POSITIVE_INFINITY, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(6.0F, 0.0F, 4.0F, -1.0F, 12.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 0.0F, 2.0F, 8.0F, Float.NaN, false));
        assertFalse(AiAimingReadiness.isAimReady(
                3.0F, 0.0F, 6.0F, 20.0F, Float.POSITIVE_INFINITY, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 0.0F, 2.0F, 8.0F, -5.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 0.0F, 2.0F, 8.0F, 0.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(2.2F, 0.0F, 3.0F, 5.0F, 15.0F, false, Float.NaN));

        // 安全锥健康对照：锥内阻塞、锥外放行、贴身 0.35 内排除、超检查半径放行
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, new float[]{4.0F}, new float[]{0.3F}, 1));
        assertFalse(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, new float[]{4.0F}, new float[]{2.5F}, 1));
        assertFalse(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, new float[]{0.2F}, new float[]{0.0F}, 1));
        assertFalse(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, new float[]{100.0F}, new float[]{0.0F}, 1));
        assertFalse(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, new float[0], new float[0], 0));

        // 未知坐标/瞄向按阻塞停火；非单位瞄向按角度判定（半模正前方阻塞、
        // 双倍模锥外 30 度放行）；数量超出数组或数组为 null 不抛异常、按阻塞
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, new float[]{Float.NaN}, new float[]{0.0F}, 1));
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                Float.NaN, 0.0F, 1.0F, 0.0F, 8.0F, new float[]{4.0F}, new float[]{0.0F}, 1));
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, Float.NaN, 0.0F, 8.0F, new float[]{4.0F}, new float[]{0.0F}, 1));
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 0.0F, 0.0F, 8.0F, new float[]{4.0F}, new float[]{0.0F}, 1));
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 0.5F, 0.0F, 8.0F, new float[]{4.0F}, new float[]{0.0F}, 1));
        assertFalse(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 2.0F, 0.0F, 8.0F,
                new float[]{3.464F}, new float[]{2.0F}, 1));
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, Float.NaN, new float[]{100.0F}, new float[]{0.0F}, 1));
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, new float[]{4.0F}, new float[]{0.0F}, 2));
        assertTrue(AiAimingReadiness.isBlockedByFriendlyCone(
                0.0F, 0.0F, 1.0F, 0.0F, 8.0F, null, null, 1));
    }
}

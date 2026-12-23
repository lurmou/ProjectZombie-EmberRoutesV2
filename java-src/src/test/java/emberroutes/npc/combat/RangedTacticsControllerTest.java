package emberroutes.npc.combat;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RangedTacticsControllerTest {
    @Test
    void vanillaAimAndRecoilReadinessGatesWork() {
        assertTrue(AiAimingReadiness.isAimReady(1.0F, 0.0F, 2.0F, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 1.5F, 2.0F, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(6.0F, 0.0F, 2.0F, 8.0F, 14.0F, false));
        assertFalse(AiAimingReadiness.isAimReady(1.0F, 0.0F, 12.0F, 8.0F, 14.0F, false));
    }

    @Test
    void blockedLosTriggersLateralSidestepInsteadOfMeleeCharge() {
        RangedTacticsController.RepositionCommand cmd = new RangedTacticsController.RepositionCommand();
        EmberSquadDirector.PassabilityProbe allWalkable = (x1, y1, x2, y2, z) -> true;
        // 假设正东方向 x=5 处有一根柱子挡住从 (0,0) 看向 (10,0) 的射线，但侧移到 |y|>=1.0 就能看清目标
        RangedTacticsController.LosProbe pillarLos = (x1, y1, x2, y2, z) -> Math.abs(y1) >= 1.0F;

        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                10.0F, 0.0F,
                15.0F, 2.75F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, pillarLos, cmd);

        assertTrue(cmd.shouldMove);
        assertTrue(cmd.directVector);
        assertTrue(cmd.foundClearLos);
        assertTrue(cmd.aimWhileMoving);
        assertTrue(Math.abs(cmd.dirY) > 0.8F);
        assertTrue(Math.abs(cmd.goalY) >= 1.0F);
    }

    @Test
    void holdAnchorPreventsSteppingOutsideDefenseCircle() {
        RangedTacticsController.RepositionCommand cmd = new RangedTacticsController.RepositionCommand();
        EmberSquadDirector.PassabilityProbe allWalkable = (x1, y1, x2, y2, z) -> true;
        RangedTacticsController.LosProbe alwaysClear = (x1, y1, x2, y2, z) -> true;

        // 敌贴到 2.0m 触发后撤，但角色已在原地驻守圆边缘 (0, 0)，驻守中心在 (4.2, 0) 半径 4.3m -> 往左逃出就会越界，应禁止退离
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                2.0F, 0.0F,
                14.0F, 2.75F,
                true, false,
                true, 4.2F, 0.0F, 4.3F,
                allWalkable, alwaysClear, cmd);
        assertFalse(cmd.shouldMove);
    }

    @Test
    void rangedRetreatAvoidsRearZombiePackAndFlagsBoxedIn() {
        EmberSquadDirector dir = new EmberSquadDirector();
        int standing = CombatTargetState.FLAG_VALID | CombatTargetState.FLAG_STANDING;
        // 前方主目标在 (12.0, 10.0) 触发后撤 (dist=2.0 < 2.75)，背后 (8.0, 10.0) 周围有僵尸群
        dir.upsertManualThreat(1, 12.0F, 10.0F, 0.0F, 0.0F, 0.0F, standing, 1000L);
        dir.upsertManualThreat(2, 8.0F, 10.0F, 0.0F, 0.0F, 0.0F, standing, 1000L);
        dir.upsertManualThreat(3, 8.2F, 10.5F, 0.0F, 0.0F, 0.0F, standing, 1000L);
        dir.upsertManualThreat(4, 8.2F, 9.5F, 0.0F, 0.0F, 0.0F, standing, 1000L);

        RangedTacticsController.RepositionCommand cmd = new RangedTacticsController.RepositionCommand();
        EmberSquadDirector.PassabilityProbe allWalkable = (x1, y1, x2, y2, z) -> true;
        RangedTacticsController.LosProbe alwaysClear = (x1, y1, x2, y2, z) -> true;

        RangedTacticsController.computeRangedReposition(
                10.0F, 10.0F, 0,
                12.0F, 10.0F,
                15.0F, 2.75F,
                true, false,
                false, 0.0F, 0.0F, 0.0F,
                dir, allWalkable, alwaysClear, cmd);
        assertTrue(cmd.shouldMove);
        assertFalse(cmd.retreatBlocked);
        assertTrue(Math.abs(cmd.dirY) > 0.55F,
                "Ranged retreat must steer laterally instead of backing into rear pack, dir=("
                        + cmd.dirX + ", " + cmd.dirY + ")");

        // 四面 1.0m 内都被僵尸围死 -> retreatBlocked 必须置位，交上层触发应急推搡
        dir.clearAllThreats();
        dir.upsertManualThreat(11, 11.0F, 10.0F, 0.0F, 0.0F, 0.0F, standing, 2000L);
        dir.upsertManualThreat(12, 9.0F, 10.0F, 0.0F, 0.0F, 0.0F, standing, 2000L);
        dir.upsertManualThreat(13, 10.0F, 11.0F, 0.0F, 0.0F, 0.0F, standing, 2000L);
        dir.upsertManualThreat(14, 10.0F, 9.0F, 0.0F, 0.0F, 0.0F, standing, 2000L);

        RangedTacticsController.computeRangedReposition(
                10.0F, 10.0F, 0,
                11.0F, 10.0F,
                15.0F, 2.75F,
                true, false,
                false, 0.0F, 0.0F, 0.0F,
                dir, allWalkable, alwaysClear, cmd);
        assertTrue(cmd.retreatBlocked, "Surrounded ranged NPC within 1.0m on all 4 sides must report retreatBlocked=true");
    }

    @Test
    void diagonalSidestepMustNotCrossIntoRetreatZone() {
        RangedTacticsController.RepositionCommand cmd = new RangedTacticsController.RepositionCommand();
        EmberSquadDirector.PassabilityProbe allWalkable = (x1, y1, x2, y2, z) -> true;
        // 只有斜前候选（x>1）能看清目标：敌在 3.0 格（后撤线 2.55 之外）时，
        // 斜前 35° 终点距敌 1.78 格、55° 终点 2.47 格，都跨进后撤区，必须全部拒绝；
        // 距离 <=4 也不下发 A* 绕行，于是本 tick 不动（旧下限 0.65*2.55 会放行 35°）。
        RangedTacticsController.LosProbe diagonalOnly = (x1, y1, x2, y2, z) -> x1 > 1.0F;
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                3.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, diagonalOnly, cmd);
        assertFalse(cmd.shouldMove,
                "Diagonal sidestep ending inside the retreat zone must be rejected");

        // 健康对照：敌在 10 格时斜前终点距敌约 8.44 格，仍正常切角。
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                10.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, diagonalOnly, cmd);
        assertTrue(cmd.shouldMove);
        assertTrue(Math.hypot(10.0F - cmd.goalX, cmd.goalY) >= 2.55F);

        // 已在后撤区内（敌 2.0 格）时，纯侧移终点距敌 2.33 格、比当前更远，仍应放行拉开。
        RangedTacticsController.LosProbe lateralOnly =
                (x1, y1, x2, y2, z) -> Math.abs(y1) >= 1.0F && Math.abs(x1) < 0.1F;
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                2.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, lateralOnly, cmd);
        assertTrue(cmd.shouldMove);
        assertTrue(Math.hypot(2.0F - cmd.goalX, cmd.goalY) >= 2.0F);
    }

    @Test
    void flankGoalStaysWithinShortMaxRange() {
        RangedTacticsController.RepositionCommand cmd = new RangedTacticsController.RepositionCommand();
        EmberSquadDirector.PassabilityProbe allWalkable = (x1, y1, x2, y2, z) -> true;
        RangedTacticsController.LosProbe neverClear = (x1, y1, x2, y2, z) -> false;

        // 短射程 maxRange=4 且局部无直达视线：A* 绕行目标到敌距离不得超过射程
        // （旧公式环半径 4.0 加侧移 2.2，目标距敌 4.57 格、落在射程外）。
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                10.0F, 0.0F,
                4.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, neverClear, cmd);
        assertTrue(cmd.shouldMove);
        assertFalse(cmd.directVector);
        double goalDist = Math.hypot(10.0F - cmd.goalX, cmd.goalY);
        assertTrue(goalDist <= 4.001, "Flank goal must stay in range, goalDist=" + goalDist);
        assertTrue(goalDist >= 2.55F, "Flank goal must stay out of melee, goalDist=" + goalDist);

        // 健康对照：长射程绕行目标保持原口径（环半径 0.75*maxRange，距敌约 11.46 格）。
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                20.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, neverClear, cmd);
        assertTrue(cmd.shouldMove);
        double longGoalDist = Math.hypot(20.0F - cmd.goalX, cmd.goalY);
        assertTrue(longGoalDist > 11.0 && longGoalDist <= 15.0,
                "Long-range flank goal unchanged, goalDist=" + longGoalDist);
    }

    @Test
    void flankGoalPicksSideWithClearLos() {
        RangedTacticsController.RepositionCommand cmd = new RangedTacticsController.RepositionCommand();
        EmberSquadDirector.PassabilityProbe allWalkable = (x1, y1, x2, y2, z) -> true;
        // 只有南侧绕行目标区 (x>=1.9, y<=-2) 有清晰射界：局部侧移候选 x<=1.64
        // 全部失败后走 A* 绕行，目标必须选南侧 (2,-2.2)，不能固定选北侧
        // (2,+2.2)——北侧目标仍被挡、到了也打不了。
        RangedTacticsController.LosProbe southFlankOnly =
                (x1, y1, x2, y2, z) -> x1 >= 1.9F && y1 <= -2.0F;
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                6.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, southFlankOnly, cmd);
        assertTrue(cmd.shouldMove);
        assertFalse(cmd.directVector);
        assertTrue(cmd.foundClearLos);
        assertEquals(2.0F, cmd.goalX, 0.001F);
        assertEquals(-2.2F, cmd.goalY, 0.001F);

        // 健康对照：两侧都无 LOS 时保持原 +perp 侧目标不变。
        RangedTacticsController.LosProbe neverClear = (x1, y1, x2, y2, z) -> false;
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                6.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, neverClear, cmd);
        assertTrue(cmd.shouldMove);
        assertFalse(cmd.foundClearLos);
        assertEquals(2.0F, cmd.goalX, 0.001F);
        assertEquals(2.2F, cmd.goalY, 0.001F);

        // 健康对照：只有北侧（原 +perp 侧）有 LOS 时仍选北侧。
        RangedTacticsController.LosProbe northFlankOnly =
                (x1, y1, x2, y2, z) -> x1 >= 1.9F && y1 >= 2.0F;
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                6.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                allWalkable, northFlankOnly, cmd);
        assertTrue(cmd.shouldMove);
        assertTrue(cmd.foundClearLos);
        assertEquals(2.2F, cmd.goalY, 0.001F);

        // 两侧都有 LOS 时选威胁危险度低的一侧：北侧目标点站着另一只丧尸。
        EmberSquadDirector dir = new EmberSquadDirector();
        int standing = CombatTargetState.FLAG_VALID | CombatTargetState.FLAG_STANDING;
        dir.upsertManualThreat(1, 2.0F, 2.2F, 0.0F, 0.0F, 0.0F, standing, 1000L);
        RangedTacticsController.LosProbe flankOnly = (x1, y1, x2, y2, z) -> x1 >= 1.9F;
        RangedTacticsController.computeRangedReposition(
                0.0F, 0.0F, 0,
                6.0F, 0.0F,
                15.0F, 2.55F,
                false, false,
                false, 0.0F, 0.0F, 0.0F,
                dir, allWalkable, flankOnly, cmd);
        assertTrue(cmd.shouldMove);
        assertTrue(cmd.foundClearLos);
        assertEquals(-2.2F, cmd.goalY, 0.001F);
    }
}

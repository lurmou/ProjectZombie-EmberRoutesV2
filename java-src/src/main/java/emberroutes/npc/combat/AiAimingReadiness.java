package emberroutes.npc.combat;

/**
 * 第 6B 号战斗微操内核：{@code AiAimingReadiness}（原版缩圈就绪判定 + {@code ±12°} 友军安全锥开火门控，零 {@code zombie.*} 依赖）。
 *
 * <p><b>B42 全链路核实对齐</b>：{@code IsoPlayer.updateInternal2:2473} 与 {@code IsoGameCharacter.updateInternal:9575}
 * 已每帧为 {@code IsoNPC} 原生衰减 {@code aimingDelay / recoilDelay / meleeDelay}；
 * 本类<b>绝不重复递减</b>上述延迟（防止出现 2 倍速作弊缩圈），仅结合目标距离急迫度与 {@code NpcVirtualAim} 跟踪误差计算开火许可。</p>
 */
public final class AiAimingReadiness {
    public static final float FRIENDLY_SAFETY_CONE_DEG = 12.0F;
    public static final float MIN_ALLY_CONE_DIST = 0.35F;

    private AiAimingReadiness() {}

    /** 纯函数判定是否已通过瞄准缩圈与角误差门限（供单测及运行期共享）。 */
    public static boolean isAimReady(
            float engineAimingDelay,
            float engineRecoilDelay,
            float virtualAimErrorDeg,
            float targetDistTiles,
            float maxWeaponRange,
            boolean shotgun) {
        return isAimReady(
                engineAimingDelay, engineRecoilDelay, virtualAimErrorDeg,
                targetDistTiles, maxWeaponRange, shotgun, 0.0F);
    }

    /** 结合引擎 {@code beenMovingFor} 动态收紧中远距移动射击精度门控。 */
    public static boolean isAimReady(
            float engineAimingDelay,
            float engineRecoilDelay,
            float virtualAimErrorDeg,
            float targetDistTiles,
            float maxWeaponRange,
            boolean shotgun,
            float beenMovingFor) {
        // 开火门控 fail-closed：NaN 与任何阈值比较都为假，旧判定下 aimingDelay/recoilDelay
        // 为 NaN 时两道延迟门全部放行、maxWeaponRange 为 NaN 时落进 normRange=0.5 回退、
        // 目标距离 +Infinity/负距离/负角误差同样能判就绪。未知不等于安全（同 StaggerPressure
        // 口径）：任一输入非有限，或角误差/距离为负、射程非正，一律不就绪。有限负延迟
        // （引擎延迟衰减过零）与小射程 normRange 回退保持原口径。
        if (!Float.isFinite(engineAimingDelay)
                || !Float.isFinite(engineRecoilDelay)
                || !Float.isFinite(virtualAimErrorDeg)
                || virtualAimErrorDeg < 0.0F
                || !Float.isFinite(targetDistTiles)
                || targetDistTiles < 0.0F
                || !Float.isFinite(maxWeaponRange)
                || maxWeaponRange <= 0.0F
                || !Float.isFinite(beenMovingFor)) {
            return false;
        }
        if (engineRecoilDelay > 0.5F) {
            return false;
        }
        float normRange = maxWeaponRange > 0.5F
                ? Math.max(0.0F, Math.min(1.0F, targetDistTiles / maxWeaponRange))
                : 0.5F;
        // 贴脸高急迫度允许更快甩枪扣扳机，远距离要求更大程度等待原生 aimingDelay 缩圈完成
        float allowedAimingDelay = (targetDistTiles <= 2.4F)
                ? (shotgun ? 14.0F : 9.0F)
                : (3.5F * (1.0F - normRange * 0.72F));
        float maxAngleErrDeg = (targetDistTiles <= 2.6F)
                ? (shotgun ? 14.0F : 10.0F)
                : (shotgun ? 9.0F : Math.max(3.2F, 6.5F * (1.0F - normRange * 0.45F)));
        if (beenMovingFor > 0.15F && targetDistTiles > 3.0F) {
            allowedAimingDelay *= 0.75F;
            maxAngleErrDeg *= 0.85F;
        }
        if (engineAimingDelay > allowedAimingDelay) {
            return false;
        }
        return virtualAimErrorDeg <= maxAngleErrDeg;
    }

    /**
     * {@code ±12°} 友军安全射界锥检查（C7 硬免伤之外的战术停火礼仪，避免射手浪费弹药往队友背上打）。
     */
    public static boolean isBlockedByFriendlyCone(
            float shooterX,
            float shooterY,
            float aimDirX,
            float aimDirY,
            float targetDist,
            float[] allyXs,
            float[] allyYs,
            int allyCount) {
        if (allyCount <= 0) {
            return false;
        }
        // 声称有友军却拿不到坐标（数组为 null 或数量超出数组）：无法核实安全锥，
        // fail-closed 停火，而不是抛越界异常或当作无人。
        if (allyXs == null || allyYs == null
                || allyCount > Math.min(allyXs.length, allyYs.length)) {
            return true;
        }
        float cosHalfCone = (float) Math.cos(Math.toRadians(FRIENDLY_SAFETY_CONE_DEG));
        float maxCheckDist = targetDist + 0.65F;
        for (int i = 0; i < allyCount; i++) {
            if (isPointInsideCone(shooterX, shooterY, aimDirX, aimDirY, cosHalfCone, maxCheckDist, allyXs[i], allyYs[i])) {
                return true;
            }
        }
        return false;
    }

    /** 单个友军坐标是否落入射手前方 {@code ±12°} 安全锥内。 */
    public static boolean isPointInsideCone(
            float shooterX,
            float shooterY,
            float aimDirX,
            float aimDirY,
            float cosHalfCone,
            float maxCheckDist,
            float allyX,
            float allyY) {
        // 安全锥 fail-closed：射手/瞄向/友军坐标、锥角余弦或检查半径任一非有限
        // （或半径为负、余弦越界、瞄向为零向量）时无法核实友军是否在锥内，
        // 按「在锥内」停火。旧判定下 NaN 坐标/瞄向的点积为 NaN、比较为假，
        // 直接放行开火。瞄向先归一化：非单位瞄向旧判定会按模长缩放点积，
        // 半模瞄向时正前方友军也不阻塞、双倍模时锥外 30° 友军反被阻塞。
        if (!Float.isFinite(shooterX)
                || !Float.isFinite(shooterY)
                || !Float.isFinite(aimDirX)
                || !Float.isFinite(aimDirY)
                || !Float.isFinite(cosHalfCone)
                || cosHalfCone < -1.0F
                || cosHalfCone > 1.0F
                || !Float.isFinite(maxCheckDist)
                || maxCheckDist < 0.0F
                || !Float.isFinite(allyX)
                || !Float.isFinite(allyY)) {
            return true;
        }
        double aimLen = Math.hypot(aimDirX, aimDirY);
        if (!(aimLen > 0.0)) {
            return true;
        }
        double dx = (double) allyX - shooterX;
        double dy = (double) allyY - shooterY;
        double distSq = dx * dx + dy * dy;
        if (distSq < (double) MIN_ALLY_CONE_DIST * MIN_ALLY_CONE_DIST
                || distSq > (double) maxCheckDist * maxCheckDist) {
            return false;
        }
        double dist = Math.sqrt(distSq);
        double dot = (dx / dist) * (aimDirX / aimLen) + (dy / dist) * (aimDirY / aimLen);
        return dot >= cosHalfCone;
    }
}

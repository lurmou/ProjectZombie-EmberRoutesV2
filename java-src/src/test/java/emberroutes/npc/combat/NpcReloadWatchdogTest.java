package emberroutes.npc.combat;

import emberroutes.npc.combat.NpcReloadAction.Phase;
import emberroutes.npc.combat.NpcReloadAction.WatchdogAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 看门狗按阶段分发：旧实现按 kind 分发，LOAD_BULLETS/INSERT_MAG 进入拉栓阶段后
 * 看门狗仍调 handleLoadFinished（无限重启拉栓 / 未上膛直接完成），RACK 已拉栓时
 * 看门狗重复拉栓退出活弹。
 */
class NpcReloadWatchdogTest {

    @Test
    void watchdogDispatchesByPhaseNotKind() {
        assertEquals(WatchdogAction.UNLOAD_FINISHED, NpcReloadAction.watchdogAction(Phase.UNLOAD, false));
        assertEquals(WatchdogAction.LOAD_FINISHED, NpcReloadAction.watchdogAction(Phase.LOAD, false));
        // 拉栓阶段未拉栓：补拉栓后完成（LOAD_BULLETS/INSERT_MAG/RACK/UNJAM 同此口径）
        assertEquals(WatchdogAction.RACK_THEN_COMPLETE, NpcReloadAction.watchdogAction(Phase.RACK, false));
        // 已拉栓只等 rackingFinished：直接完成，绝不第二次拉栓
        assertEquals(WatchdogAction.COMPLETE_ONLY, NpcReloadAction.watchdogAction(Phase.RACK, true));
        // 尚未进入任何阶段（onStart 失败路径）：直接完成
        assertEquals(WatchdogAction.COMPLETE_ONLY, NpcReloadAction.watchdogAction(null, false));
    }
}

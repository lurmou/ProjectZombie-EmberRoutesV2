package emberroutes.npc.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 最佳弹匣候选裁决：主栏 / 原版 getBestMagazine / 背囊三候选按弹量比较，
 * 同弹量按优先顺序（主栏免掏包）。主栏残弹不得短路背囊满弹匣。
 */
class NpcWeaponSelectorTest {

    @Test
    void fullerBagMagazineBeatsMainLeftover() {
        // 主栏 1 发、背囊 30 发：选背囊（旧逻辑主栏短路，换弹阈值被误判为不换）
        assertEquals(2, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{1, 0, 30}));
        // 原版候选最满时选原版
        assertEquals(1, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{1, 30, 10}));
    }

    @Test
    void healthyFormsKeepPreferenceOrder() {
        // 主栏最满 / 只有主栏 / 只有背囊：与旧行为一致
        assertEquals(0, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{30, 0, 1}));
        assertEquals(0, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{7, 0, 0}));
        assertEquals(2, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{0, 0, 9}));
        // 同弹量取靠前者：主栏 > 原版 > 背囊，免掏包
        assertEquals(0, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{10, 10, 10}));
        assertEquals(1, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{0, 10, 10}));
    }

    @Test
    void emptyCandidatesPickNothing() {
        assertEquals(-1, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{0, 0, 0}));
        assertEquals(-1, NpcWeaponSelector.pickBestMagazineCandidate(new int[]{}));
        assertEquals(-1, NpcWeaponSelector.pickBestMagazineCandidate(null));
    }
}

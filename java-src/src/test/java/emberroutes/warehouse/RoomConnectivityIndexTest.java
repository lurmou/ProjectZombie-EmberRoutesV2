package emberroutes.warehouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import emberroutes.warehouse.RoomConnectivityIndex.RoomTransition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 扫描来源引用计数：封墙/拆门重扫撤销旧边，多格对共撑与手动边不误删。 */
class RoomConnectivityIndexTest {

    @BeforeEach
    void setUp() {
        RoomConnectivityIndex.reset();
    }

    @AfterEach
    void tearDown() {
        RoomConnectivityIndex.reset();
    }

    @Test
    void scannedEdgeRemovedWhenPortalDisappearsOnRescan() {
        long key = RoomConnectivityIndex.scanSourceKey(10, 10, 0, 1, 0);
        RoomConnectivityIndex.updateScannedEdge("s1", key, 0, 10L, 20L, true);
        assertEquals(RoomTransition.DIRECT_DOOR, RoomConnectivityIndex.classify("s1", 0, 10L, 0, 20L));

        // 封墙后重扫同一格对：旧边必须撤销，分类回落到绕行惩罚
        RoomConnectivityIndex.updateScannedEdge("s1", key, 0, 10L, 20L, false);
        assertEquals(RoomTransition.INDIRECT_DETOUR, RoomConnectivityIndex.classify("s1", 0, 10L, 0, 20L));
        assertFalse(RoomConnectivityIndex.hasDirectDoor("s1", 0, 20L, 10L));
    }

    @Test
    void sameSquarePairFromBothSidesSharesOneSourceKey() {
        long east = RoomConnectivityIndex.scanSourceKey(10, 10, 0, 1, 0);
        long west = RoomConnectivityIndex.scanSourceKey(11, 10, 0, -1, 0);
        long south = RoomConnectivityIndex.scanSourceKey(10, 10, 0, 0, 1);
        long north = RoomConnectivityIndex.scanSourceKey(10, 11, 0, 0, -1);
        assertEquals(east, west);
        assertEquals(south, north);
        assertTrue(east != south);

        // 从东侧登记、从西侧重扫撤销：同一来源键，边应消失
        RoomConnectivityIndex.updateScannedEdge("s1", east, 0, 10L, 20L, true);
        RoomConnectivityIndex.updateScannedEdge("s1", west, 0, 20L, 10L, false);
        assertFalse(RoomConnectivityIndex.hasDirectDoor("s1", 0, 10L, 20L));
    }

    @Test
    void edgeSurvivesWhileAnotherSquarePairStillSupportsIt() {
        long keyA = RoomConnectivityIndex.scanSourceKey(10, 10, 0, 1, 0);
        long keyB = RoomConnectivityIndex.scanSourceKey(10, 11, 0, 1, 0);
        RoomConnectivityIndex.updateScannedEdge("s1", keyA, 0, 10L, 20L, true);
        RoomConnectivityIndex.updateScannedEdge("s1", keyB, 0, 10L, 20L, true);
        // 同一格对重复重扫不叠加计数
        RoomConnectivityIndex.updateScannedEdge("s1", keyA, 0, 10L, 20L, true);

        RoomConnectivityIndex.updateScannedEdge("s1", keyA, 0, 10L, 20L, false);
        assertTrue(RoomConnectivityIndex.hasDirectDoor("s1", 0, 10L, 20L));

        RoomConnectivityIndex.updateScannedEdge("s1", keyB, 0, 10L, 20L, false);
        assertFalse(RoomConnectivityIndex.hasDirectDoor("s1", 0, 10L, 20L));
    }

    @Test
    void scannedSourceMovingToAnotherRoomPairReleasesOldEdge() {
        long key = RoomConnectivityIndex.scanSourceKey(10, 10, 0, 1, 0);
        RoomConnectivityIndex.updateScannedEdge("s1", key, 0, 10L, 20L, true);
        // 房间重划后同一格对改连 10-30：旧边撤销、新边登记
        RoomConnectivityIndex.updateScannedEdge("s1", key, 0, 10L, 30L, true);
        assertFalse(RoomConnectivityIndex.hasDirectDoor("s1", 0, 10L, 20L));
        assertTrue(RoomConnectivityIndex.hasDirectDoor("s1", 0, 10L, 30L));
    }

    @Test
    void manualEdgeAndOtherSettlementSurviveScanRemoval() {
        RoomConnectivityIndex.recordDoorEdge("s1", 0, 40L, 50L);
        long key = RoomConnectivityIndex.scanSourceKey(10, 10, 0, 1, 0);
        RoomConnectivityIndex.updateScannedEdge("s1", key, 0, 40L, 50L, true);
        RoomConnectivityIndex.updateScannedEdge("s2", key, 0, 10L, 20L, true);

        RoomConnectivityIndex.updateScannedEdge("s1", key, 0, 40L, 50L, false);
        assertTrue(RoomConnectivityIndex.hasDirectDoor("s1", 0, 40L, 50L));
        assertTrue(RoomConnectivityIndex.hasDirectDoor("s2", 0, 10L, 20L));

        RoomConnectivityIndex.invalidateSettlement("s2");
        assertFalse(RoomConnectivityIndex.hasDirectDoor("s2", 0, 10L, 20L));
        assertTrue(RoomConnectivityIndex.hasDirectDoor("s1", 0, 40L, 50L));
    }
}

package emberroutes.npc.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 巡回计划租约覆盖判定：任一源箱/目标箱租约失败或部分预留时整趟放弃，
 * 不留下取不到的幻影卸货项或无处卸货的已取物品。
 */
class BatchTourBuilderTest {

    @Test
    void outReservationMustCoverEveryPickedItem() {
        assertTrue(BatchTourBuilder.reservationCovers(1, 1));
        assertTrue(BatchTourBuilder.reservationCovers(3, 3));
        assertTrue(BatchTourBuilder.reservationCovers(5, 3));
        // 部分预留（并发下可用件数被别的 NPC 先占）视为失败
        assertFalse(BatchTourBuilder.reservationCovers(1, 3));
        assertFalse(BatchTourBuilder.reservationCovers(0, 1));
        assertFalse(BatchTourBuilder.reservationCovers(3, 0));
    }

    @Test
    void inReservationMustCoverPlannedWeight() {
        assertTrue(BatchTourBuilder.reservationCoversWeight(2.5, 2.5));
        assertTrue(BatchTourBuilder.reservationCoversWeight(3.0, 2.5));
        assertFalse(BatchTourBuilder.reservationCoversWeight(2.0, 2.5));
        assertFalse(BatchTourBuilder.reservationCoversWeight(0.0, 0.5));
        assertFalse(BatchTourBuilder.reservationCoversWeight(2.5, 0.0));
    }
}

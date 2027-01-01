package emberroutes.warehouse;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脏格生产者谓词契约：消费端在同一格上同时维护容器索引与床/椅/工位槽位，
 * 生产者只认容器时，无容器家具增删不标脏、槽位永不重扫。
 */
class ContainerDirtyQueueTest {

    @Test
    void containerObjectMarksSquare() {
        assertTrue(ContainerDirtyQueue.shouldMarkSquare(true, false));
    }

    @Test
    void smartFurnitureWithoutContainerMarksSquare() {
        // 无容器床/椅/工位：旧谓词漏标，本轮修复的核心形态
        assertTrue(ContainerDirtyQueue.shouldMarkSquare(false, true));
    }

    @Test
    void containerAndSmartFurnitureMarksSquare() {
        assertTrue(ContainerDirtyQueue.shouldMarkSquare(true, true));
    }

    @Test
    void plainObjectDoesNotMarkSquare() {
        // 健康对照：普通墙/地板类对象不入队，保持原过滤的性能意图
        assertFalse(ContainerDirtyQueue.shouldMarkSquare(false, false));
    }
}

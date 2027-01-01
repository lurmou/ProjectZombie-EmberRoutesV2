package emberroutes.warehouse;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WarehouseAggregateTest {
    private static WarehouseFastIndex.ContainerContribution loaded(
            String id, double capacity, double usedWeight) {
        WarehouseFastIndex.ContainerContribution c =
                new WarehouseFastIndex.ContainerContribution(id, 0, 0, 0);
        c.status = WarehouseFastIndex.STATUS_LOADED;
        c.capacity = WarehouseFastIndex.sanitizeCapacity(capacity);
        c.usedWeight = WarehouseFastIndex.sanitizeUsedWeight(usedWeight, c.capacity);
        return c;
    }

    @Test
    void healthyTotalsAddAndSubtractExactly() {
        WarehouseFastIndex.Aggregate a = new WarehouseFastIndex.Aggregate();
        WarehouseFastIndex.ContainerContribution x = loaded("x", 100, 40);
        WarehouseFastIndex.ContainerContribution y = loaded("y", 50, 10);
        a.add(x);
        a.add(y);
        assertEquals(150.0, a.totalCapacityValue());
        assertEquals(50.0, a.totalUsedWeightValue());
        a.subtract(x);
        assertEquals(50.0, a.totalCapacityValue());
        assertEquals(10.0, a.totalUsedWeightValue());
        a.subtract(y);
        assertEquals(0.0, a.totalCapacityValue());
        assertEquals(0.0, a.totalUsedWeightValue());
    }

    @Test
    void infiniteCapacityIsCountedNotSummed() {
        // 旧口径：totalCapacity += Inf 后 subtract 做 Inf - Inf = NaN，
        // 无限容器移除后总账永久 NaN。
        WarehouseFastIndex.Aggregate a = new WarehouseFastIndex.Aggregate();
        WarehouseFastIndex.ContainerContribution finite = loaded("f", 100, 40);
        WarehouseFastIndex.ContainerContribution infinite =
                loaded("i", Double.POSITIVE_INFINITY, 10);
        WarehouseFastIndex.ContainerContribution infinite2 =
                loaded("j", Double.POSITIVE_INFINITY, 5);
        a.add(finite);
        a.add(infinite);
        assertEquals(Double.POSITIVE_INFINITY, a.totalCapacityValue());
        assertEquals(50.0, a.totalUsedWeightValue());
        a.add(infinite2);
        a.subtract(infinite);
        // 还有一个无限容器，总容量仍为 +Inf
        assertEquals(Double.POSITIVE_INFINITY, a.totalCapacityValue());
        a.subtract(infinite2);
        // 全部无限容器移除后恢复有限总和，不是 NaN
        assertEquals(100.0, a.totalCapacityValue());
        assertEquals(40.0, a.totalUsedWeightValue());
    }

    @Test
    void badCapacityAndUsedWeightDoNotPoisonTotals() {
        WarehouseFastIndex.Aggregate a = new WarehouseFastIndex.Aggregate();
        WarehouseFastIndex.ContainerContribution finite = loaded("f", 100, 40);
        a.add(finite);
        // NaN 容量按 0、NaN 已用按装满（容量 0 即 0）
        WarehouseFastIndex.ContainerContribution nanCap =
                loaded("n", Double.NaN, Double.NaN);
        a.add(nanCap);
        assertEquals(100.0, a.totalCapacityValue());
        assertEquals(40.0, a.totalUsedWeightValue());
        a.subtract(nanCap);
        // -Infinity 容量/已用按 0
        WarehouseFastIndex.ContainerContribution negInf =
                loaded("m", Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY);
        a.add(negInf);
        assertEquals(100.0, a.totalCapacityValue());
        assertEquals(40.0, a.totalUsedWeightValue());
        a.subtract(negInf);
        // 有限容量 + NaN/+Inf 已用按装满计入，移除后严格互逆
        WarehouseFastIndex.ContainerContribution nanUsed =
                loaded("u", 50, Double.NaN);
        a.add(nanUsed);
        assertEquals(150.0, a.totalCapacityValue());
        assertEquals(90.0, a.totalUsedWeightValue());
        assertEquals(1, a.fullCount);
        a.subtract(nanUsed);
        assertEquals(100.0, a.totalCapacityValue());
        assertEquals(40.0, a.totalUsedWeightValue());
        assertEquals(0, a.fullCount);
        WarehouseFastIndex.ContainerContribution infUsed =
                loaded("v", 50, Double.POSITIVE_INFINITY);
        a.add(infUsed);
        assertEquals(90.0, a.totalUsedWeightValue());
        a.subtract(infUsed);
        assertEquals(40.0, a.totalUsedWeightValue());
    }

    @Test
    void infiniteCapacityWithBadUsedWeightRecovers() {
        // 无限容器 + NaN 已用：已用按装满即 +Inf，单独计数，移除后恢复
        WarehouseFastIndex.Aggregate a = new WarehouseFastIndex.Aggregate();
        WarehouseFastIndex.ContainerContribution finite = loaded("f", 100, 40);
        WarehouseFastIndex.ContainerContribution infinite =
                loaded("i", Double.POSITIVE_INFINITY, Double.NaN);
        a.add(finite);
        a.add(infinite);
        assertEquals(Double.POSITIVE_INFINITY, a.totalCapacityValue());
        assertEquals(Double.POSITIVE_INFINITY, a.totalUsedWeightValue());
        a.subtract(infinite);
        assertEquals(100.0, a.totalCapacityValue());
        assertEquals(40.0, a.totalUsedWeightValue());
    }

    @Test
    void sanitizeMatchesRegistryRules() {
        assertEquals(0.0, WarehouseFastIndex.sanitizeCapacity(Double.NaN));
        assertEquals(0.0, WarehouseFastIndex.sanitizeCapacity(-5));
        assertEquals(0.0,
                WarehouseFastIndex.sanitizeCapacity(Double.NEGATIVE_INFINITY));
        assertEquals(Double.POSITIVE_INFINITY,
                WarehouseFastIndex.sanitizeCapacity(Double.POSITIVE_INFINITY));
        assertEquals(100.0, WarehouseFastIndex.sanitizeCapacity(100));
        assertEquals(100.0,
                WarehouseFastIndex.sanitizeUsedWeight(Double.NaN, 100));
        assertEquals(100.0, WarehouseFastIndex.sanitizeUsedWeight(
                Double.POSITIVE_INFINITY, 100));
        assertEquals(0.0, WarehouseFastIndex.sanitizeUsedWeight(-1, 100));
        assertEquals(0.0, WarehouseFastIndex.sanitizeUsedWeight(
                Double.NEGATIVE_INFINITY, 100));
        assertEquals(40.0, WarehouseFastIndex.sanitizeUsedWeight(40, 100));
    }
}

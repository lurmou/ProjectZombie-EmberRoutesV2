package emberroutes.npc.brain;

import emberroutes.npc.IsoNPC;
import emberroutes.warehouse.ContainerDirtyQueue;
import emberroutes.warehouse.WarehouseFastIndex;
import java.util.List;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;

/**
 * 借用工具自愈归还策略：扫描背包带有 {@code ModData.ER_BorrowedFrom} 来源戳的真工具原件，
 * 空闲时步行前往原仓储容器坐标归还并清空来源戳，杜绝 6 层持久互锁账本。
 */
public final class ReturnToolAction {
    public static final String MODDATA_BORROWED_FROM_KEY = "ER_BorrowedFrom";

    private ReturnToolAction() {}

    /** 为借用的真实工具原件写入 {@code ModData.ER_BorrowedFrom} 来源容器坐标戳，供空闲时自愈归还。 */
    public static boolean markBorrowed(InventoryItem tool, String sourceContainerId) {
        if (tool == null || sourceContainerId == null || sourceContainerId.isBlank()) {
            return false;
        }
        tool.getModData().rawset(MODDATA_BORROWED_FROM_KEY, sourceContainerId);
        return true;
    }

    public static BaseAction.ItemLocation findBorrowedTool(IsoNPC npc) {
        if (npc == null || npc.getInventory() == null) {
            return null;
        }
        return BaseAction.findItemRecursive(npc.getInventory(), item ->
                item != null
                        && item.hasModData()
                        && item.getModData().rawget(MODDATA_BORROWED_FROM_KEY) instanceof String s
                        && !s.isEmpty());
    }

    /** 解析 {@code x:y:z#...} 格式坐标，返回 {@code {x, y, z}}，无法解析则返回 {@code null}。 */
    public static int[] parseSourceCoords(String sourceKey) {
        if (sourceKey == null || sourceKey.isEmpty()) {
            return null;
        }
        int hash = sourceKey.indexOf('#');
        String coordPart = hash > 0 ? sourceKey.substring(0, hash) : sourceKey;
        String[] parts = coordPart.split(":");
        if (parts.length < 3) {
            return null;
        }
        try {
            return new int[]{
                Integer.parseInt(parts[0].trim()),
                Integer.parseInt(parts[1].trim()),
                Integer.parseInt(parts[2].trim())
            };
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 直接归还结果：只有真正入仓或来源已不存在时才清除来源戳。 */
    public enum DepositResult {
        /** 工具已放入来源格仓储容器，来源戳已清除。 */
        DEPOSITED,
        /** 来源格已无任何合格仓储对象（被拆毁）：清除过期来源戳，避免死循环卡在归还节点。 */
        SOURCE_GONE,
        /**
         * 暂时无法归还（区块未加载、容器已满/不允许该物品/转为私有等）：
         * 保留来源戳，调用方冷却后重试，不能把暂时性失败当作已归还清戳。
         */
        RETRY_LATER
    }

    /** 尝试将指定借用工具原件交还给来源格上的仓储容器；清戳口径见 {@link DepositResult}。 */
    public static DepositResult tryDepositToSourceSquare(IsoNPC npc, BaseAction.ItemLocation loc, int x, int y, int z) {
        if (npc == null || loc == null || loc.item() == null || IsoWorld.instance == null) {
            return DepositResult.RETRY_LATER;
        }
        IsoCell cell = IsoWorld.instance.currentCell;
        if (cell == null) {
            return DepositResult.RETRY_LATER;
        }
        IsoGridSquare sq = cell.getGridSquare(x, y, z);
        if (sq == null) {
            // 区块未加载是暂时状态，不是来源被拆毁
            return DepositResult.RETRY_LATER;
        }
        ItemContainer target = findTargetStorageContainer(sq, loc.item());
        if (target == null) {
            if (hasAnyEligibleStorageObject(sq)) {
                // 仓储对象还在，只是已满/不允许/私有：保留来源戳稍后重试
                return DepositResult.RETRY_LATER;
            }
            loc.item().getModData().rawset(MODDATA_BORROWED_FROM_KEY, null);
            return DepositResult.SOURCE_GONE;
        }
        InventoryItem tool = loc.item();
        if (npc.getPrimaryHandItem() == tool) {
            npc.setPrimaryHandItem(null);
        }
        if (npc.getSecondaryHandItem() == tool) {
            npc.setSecondaryHandItem(null);
        }
        if (loc.container() != null) {
            loc.container().Remove(tool);
        } else if (npc.getInventory() != null) {
            npc.getInventory().Remove(tool);
        }
        tool.getModData().rawset(MODDATA_BORROWED_FROM_KEY, null);
        target.AddItem(tool);
        target.setDirty(true);
        ContainerDirtyQueue.markSquare(sq);
        return DepositResult.DEPOSITED;
    }

    /** 来源格上是否还有合格仓储对象（不论满/私有/是否允许该物品），用于区分拆毁与暂时不可用。 */
    private static boolean hasAnyEligibleStorageObject(IsoGridSquare sq) {
        List<IsoObject> objs = sq.getObjects();
        if (objs == null) {
            return false;
        }
        for (int i = 0, n = objs.size(); i < n; i++) {
            if (WarehouseFastIndex.isEligibleStorageObject(objs.get(i))) {
                return true;
            }
        }
        return false;
    }

    /** 解析 {@code ER_BorrowedFrom} 对应的实时仓储容器 ID，优先匹配完整 containerId，其次回退同格首个可用仓储对象。 */
    public static String resolveReturnContainerId(String sourceKey, InventoryItem item, int x, int y, int z) {
        if (item == null || IsoWorld.instance == null) {
            return null;
        }
        if (sourceKey != null && sourceKey.indexOf('#') > 0) {
            WarehouseFastIndex.LiveContainerRef direct = WarehouseFastIndex.resolveLiveContainer(sourceKey);
            if (direct != null
                    && direct.container() != null
                    && direct.container().hasRoomFor(null, item)
                    && direct.container().isItemAllowed(item)) {
                return sourceKey;
            }
        }
        IsoCell cell = IsoWorld.instance.currentCell;
        if (cell == null) {
            return null;
        }
        IsoGridSquare sq = cell.getGridSquare(x, y, z);
        if (sq == null || sq.getObjects() == null) {
            return null;
        }
        List<IsoObject> objs = sq.getObjects();
        for (int i = 0, n = objs.size(); i < n; i++) {
            IsoObject obj = objs.get(i);
            if (!WarehouseFastIndex.isEligibleStorageObject(obj) || WarehouseFastIndex.isObjectPrivate(obj)) {
                continue;
            }
            String cid = WarehouseFastIndex.resolveObjectContainerId(obj);
            if (cid == null) {
                continue;
            }
            WarehouseFastIndex.LiveContainerRef ref = WarehouseFastIndex.resolveLiveContainer(cid);
            if (ref != null
                    && ref.container() != null
                    && ref.container().hasRoomFor(null, item)
                    && ref.container().isItemAllowed(item)) {
                return cid;
            }
        }
        return null;
    }

    private static ItemContainer findTargetStorageContainer(IsoGridSquare sq, InventoryItem item) {
        List<IsoObject> objs = sq.getObjects();
        if (objs == null) {
            return null;
        }
        for (int i = 0, n = objs.size(); i < n; i++) {
            IsoObject obj = objs.get(i);
            if (!WarehouseFastIndex.isEligibleStorageObject(obj) || WarehouseFastIndex.isObjectPrivate(obj)) {
                continue;
            }
            int cnt = Math.max(1, obj.getContainerCount());
            for (int ci = 0; ci < cnt; ci++) {
                ItemContainer ic = obj.getContainerByIndex(ci);
                if (ic == null && ci == 0) {
                    ic = obj.getContainer();
                }
                if (WarehouseFastIndex.isEligibleContainerType(ic)
                        && ic.hasRoomFor(null, item)
                        && ic.isItemAllowed(item)) {
                    return ic;
                }
            }
        }
        return null;
    }
}

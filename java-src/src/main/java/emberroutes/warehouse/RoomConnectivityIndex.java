package emberroutes.warehouse;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;

/**
 * 同层相邻 {@code roomId} 门连通邻接表：
 * <ul>
 *   <li>在 {@link WarehouseFastIndex} / {@link SmartObjectRegistry} 扫格时零轮询记录门/门框/开口两侧 {@code roomId}；</li>
 *   <li>供 {@code SettlementTaskAuctioneer} 计算 {@link RoomTransition} 隔墙修正惩罚（+0s / +2.5s / +9.0s / +12.0s/层）。</li>
 * </ul>
 */
public final class RoomConnectivityIndex {
    public enum RoomTransition {
        SAME_ROOM,
        DIRECT_DOOR,
        INDIRECT_DETOUR,
        CROSS_FLOOR
    }

    /** 缺失或尚未采样房间号时的哨兵值（不做无门绕行误罚）；室外为 {@code -1L}（对齐原版 {@code IsoGridSquare.getRoomID()}）。 */
    public static final long UNKNOWN_ROOM_ID = Long.MIN_VALUE;

    private static final int[] CARDINAL_DX = {1, -1, 0, 0};
    private static final int[] CARDINAL_DY = {0, 0, 1, -1};

    private static final Map<String, Map<Integer, Map<Long, Set<Long>>>> ADJACENCY_BY_SETTLEMENT = new HashMap<>();

    /** 一条跨房间边的规范化标识（lo &lt; hi）。 */
    private record EdgeKey(int z, long lo, long hi) {}

    /**
     * 每条边的来源引用计数：手动 {@link #recordDoorEdge} 记一次且永不撤销；扫描来源按相邻格对
     * （规范化 sourceKey）登记，同一边可由多个格对支撑。计数归零才从邻接表摘除，
     * 避免门被拆/封墙后旧边残留、也避免多格对共撑一边时误删。
     */
    private static final Map<String, Map<EdgeKey, Integer>> EDGE_REFCOUNT_BY_SETTLEMENT = new HashMap<>();

    /** 扫描来源登记：settlementId -&gt; (相邻格对 sourceKey -&gt; 该格对当前支撑的边)。 */
    private static final Map<String, Map<Long, EdgeKey>> SCAN_SOURCES_BY_SETTLEMENT = new HashMap<>();

    private RoomConnectivityIndex() {}

    public static synchronized void reset() {
        ADJACENCY_BY_SETTLEMENT.clear();
        EDGE_REFCOUNT_BY_SETTLEMENT.clear();
        SCAN_SOURCES_BY_SETTLEMENT.clear();
    }

    public static synchronized void invalidateSettlement(String settlementId) {
        if (settlementId != null) {
            ADJACENCY_BY_SETTLEMENT.remove(settlementId);
            EDGE_REFCOUNT_BY_SETTLEMENT.remove(settlementId);
            SCAN_SOURCES_BY_SETTLEMENT.remove(settlementId);
        }
    }

    private static EdgeKey edgeKey(int z, long roomA, long roomB) {
        return roomA < roomB ? new EdgeKey(z, roomA, roomB) : new EdgeKey(z, roomB, roomA);
    }

    /** 引用计数 +1；首次出现时写入邻接表。调用方须持有类锁。 */
    private static void retainEdge(String settlementId, EdgeKey edge) {
        Map<EdgeKey, Integer> counts =
                EDGE_REFCOUNT_BY_SETTLEMENT.computeIfAbsent(settlementId, k -> new HashMap<>());
        int next = counts.getOrDefault(edge, 0) + 1;
        counts.put(edge, next);
        if (next == 1) {
            Map<Integer, Map<Long, Set<Long>>> byFloor =
                    ADJACENCY_BY_SETTLEMENT.computeIfAbsent(settlementId, k -> new HashMap<>());
            Map<Long, Set<Long>> adj = byFloor.computeIfAbsent(Integer.valueOf(edge.z()), k -> new HashMap<>());
            adj.computeIfAbsent(Long.valueOf(edge.lo()), k -> new HashSet<>(4)).add(Long.valueOf(edge.hi()));
            adj.computeIfAbsent(Long.valueOf(edge.hi()), k -> new HashSet<>(4)).add(Long.valueOf(edge.lo()));
        }
    }

    /** 引用计数 -1；归零时从邻接表摘除。调用方须持有类锁。 */
    private static void releaseEdge(String settlementId, EdgeKey edge) {
        Map<EdgeKey, Integer> counts = EDGE_REFCOUNT_BY_SETTLEMENT.get(settlementId);
        if (counts == null) {
            return;
        }
        int next = counts.getOrDefault(edge, 0) - 1;
        if (next > 0) {
            counts.put(edge, next);
            return;
        }
        counts.remove(edge);
        Map<Integer, Map<Long, Set<Long>>> byFloor = ADJACENCY_BY_SETTLEMENT.get(settlementId);
        if (byFloor == null) {
            return;
        }
        Map<Long, Set<Long>> adj = byFloor.get(Integer.valueOf(edge.z()));
        if (adj == null) {
            return;
        }
        Set<Long> loNeighbors = adj.get(Long.valueOf(edge.lo()));
        if (loNeighbors != null) {
            loNeighbors.remove(Long.valueOf(edge.hi()));
        }
        Set<Long> hiNeighbors = adj.get(Long.valueOf(edge.hi()));
        if (hiNeighbors != null) {
            hiNeighbors.remove(Long.valueOf(edge.lo()));
        }
    }

    /**
     * 相邻格对的规范化来源键：以西/北侧格为基、轴向为低位，
     * 使同一格对从两侧扫描得到同一键，任一侧重扫都能撤销旧边。
     */
    static long scanSourceKey(int x, int y, int z, int dx, int dy) {
        int baseX = dx < 0 ? x - 1 : x;
        int baseY = dy < 0 ? y - 1 : y;
        long axis = dx != 0 ? 0L : 1L;
        return (ContainerDirtyQueue.packCoord(baseX, baseY, z) << 1) | axis;
    }

    /**
     * 登记/撤销某个扫描格对当前支撑的边。present=false 表示该格对已确认无门洞
     * （封墙/拆门/两侧同房间）；邻居未加载等未知形态不调用本方法，保留旧边不误撤。
     */
    static synchronized void updateScannedEdge(
            String settlementId, long sourceKey, int z, long roomA, long roomB, boolean present) {
        if (settlementId == null) {
            return;
        }
        Map<Long, EdgeKey> sources =
                SCAN_SOURCES_BY_SETTLEMENT.computeIfAbsent(settlementId, k -> new HashMap<>());
        EdgeKey next = present ? edgeKey(z, roomA, roomB) : null;
        EdgeKey prev = sources.get(Long.valueOf(sourceKey));
        if (next != null && next.equals(prev)) {
            return;
        }
        if (prev != null) {
            sources.remove(Long.valueOf(sourceKey));
            releaseEdge(settlementId, prev);
        }
        if (next != null) {
            sources.put(Long.valueOf(sourceKey), next);
            retainEdge(settlementId, next);
        }
    }

    public static synchronized void recordDoorEdge(String settlementId, int z, long roomA, long roomB) {
        if (settlementId == null || roomA == UNKNOWN_ROOM_ID || roomB == UNKNOWN_ROOM_ID || roomA == roomB) {
            return;
        }
        retainEdge(settlementId, edgeKey(z, roomA, roomB));
    }

    /**
     * 扫描单格四向邻接门/门框/连通开口，自动登记跨房间无向直通边；
     * 重扫时已封墙/拆门/两侧同房间的格对会撤销其旧边（邻居未加载则保留，不误撤）。
     */
    public static synchronized void scanSquareDoors(String settlementId, IsoGridSquare sq) {
        if (settlementId == null || sq == null) {
            return;
        }
        IsoCell cell = sq.getCell();
        if (cell == null) {
            return;
        }
        long roomA = sq.getRoomID();
        int x = sq.getX();
        int y = sq.getY();
        int z = sq.getZ();
        for (int i = 0; i < 4; i++) {
            IsoGridSquare nb = cell.getGridSquare(x + CARDINAL_DX[i], y + CARDINAL_DY[i], z);
            if (nb == null) {
                continue;
            }
            long roomB = nb.getRoomID();
            if (roomA == UNKNOWN_ROOM_ID || roomB == UNKNOWN_ROOM_ID) {
                continue;
            }
            long sourceKey = scanSourceKey(x, y, z, CARDINAL_DX[i], CARDINAL_DY[i]);
            if (roomA == roomB) {
                updateScannedEdge(settlementId, sourceKey, z, roomA, roomB, false);
                continue;
            }
            boolean hasPortal = sq.getDoorTo(nb) != null
                    || sq.isDoorTo(nb)
                    || (!sq.isWallTo(nb) && !sq.isWindowTo(nb) && !sq.isWindowBlockedTo(nb) && !sq.isStairBlockedTo(nb));
            updateScannedEdge(settlementId, sourceKey, z, roomA, roomB, hasPortal);
        }
    }

    public static synchronized boolean hasDirectDoor(String settlementId, int z, long roomA, long roomB) {
        if (settlementId == null || roomA == UNKNOWN_ROOM_ID || roomB == UNKNOWN_ROOM_ID) {
            return false;
        }
        Map<Integer, Map<Long, Set<Long>>> byFloor = ADJACENCY_BY_SETTLEMENT.get(settlementId);
        if (byFloor == null) {
            return false;
        }
        Map<Long, Set<Long>> adj = byFloor.get(Integer.valueOf(z));
        if (adj == null) {
            return false;
        }
        Set<Long> neighbors = adj.get(Long.valueOf(roomA));
        return neighbors != null && neighbors.contains(Long.valueOf(roomB));
    }

    public static RoomTransition classify(String settlementId, int zA, long roomA, int zB, long roomB) {
        if (zA != zB) {
            return RoomTransition.CROSS_FLOOR;
        }
        if (roomA == UNKNOWN_ROOM_ID || roomB == UNKNOWN_ROOM_ID || roomA == roomB) {
            return RoomTransition.SAME_ROOM;
        }
        return hasDirectDoor(settlementId, zA, roomA, roomB)
                ? RoomTransition.DIRECT_DOOR
                : RoomTransition.INDIRECT_DETOUR;
    }
}

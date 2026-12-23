package emberroutes.npc;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * NPC 快照读档长度校验回归：损坏存档的长度前缀必须以 IOException 失败，
 * 不能按声明长度直接分配（OOM），负长度也不能静默当空、让后续字段错位。
 * 解析失败时 NpcManager 不标记已加载，存盘门闩拒绝用子集覆写原文件。
 */
class NpcSnapshotReadTest {

    /** 写出 readFrom 在 worn 计数之前消费的全部字段，计数与尾部由各用例自定。 */
    private static byte[] prefixThroughIndexes() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        writeString(out, "npc-1");
        writeString(out, null);
        out.writeFloat(10.5F);
        out.writeFloat(20.5F);
        out.writeFloat(0.0F);
        out.writeFloat(90.0F);
        out.writeInt(249);
        for (int i = 0; i < 7; i++) {
            out.writeInt(-1);
        }
        out.writeInt(-1);
        out.writeInt(2);
        out.flush();
        return bos.toByteArray();
    }

    private static void writeString(DataOutputStream out, String val) throws IOException {
        if (val == null) {
            out.writeInt(-1);
            return;
        }
        byte[] utf = val.getBytes(StandardCharsets.UTF_8);
        out.writeInt(utf.length);
        out.write(utf);
    }

    private static DataInputStream streamOf(byte[]... parts) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            bos.write(part);
        }
        return new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
    }

    private static byte[] ints(int... values) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        for (int v : values) {
            out.writeInt(v);
        }
        out.flush();
        return bos.toByteArray();
    }

    @Test
    void healthySnapshotRoundTrips() throws IOException {
        NpcSnapshot src = new NpcSnapshot();
        src.npcId = "npc-7";
        src.displayName = "Ada";
        src.x = 1.5F;
        src.y = 2.5F;
        src.z = 1.0F;
        src.dirAngleDeg = 45.0F;
        src.worldVersion = 249;
        src.inventoryData = new byte[]{1, 2, 3};
        src.primaryItemIndex = 0;
        src.wornLocations = new String[]{"Hat"};
        src.wornItemIndexes = new int[]{0};
        src.attachedLocations = new String[]{"Back"};
        src.attachedItemIndexes = new int[]{1};

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        src.writeTo(new DataOutputStream(bos));
        NpcSnapshot dst = NpcSnapshot.readFrom(
                new DataInputStream(new ByteArrayInputStream(bos.toByteArray())));

        assertEquals("npc-7", dst.npcId);
        assertEquals("Ada", dst.displayName);
        assertEquals(1.5F, dst.x);
        assertArrayEquals(new byte[]{1, 2, 3}, dst.inventoryData);
        assertNull(dst.survivorDescData);
        assertArrayEquals(new String[]{"Hat"}, dst.wornLocations);
        assertArrayEquals(new int[]{1}, dst.attachedItemIndexes);
    }

    @Test
    void hugeWornCountFailsInsteadOfAllocating() throws IOException {
        DataInputStream in = streamOf(prefixThroughIndexes(), ints(Integer.MAX_VALUE));
        assertThrows(IOException.class, () -> NpcSnapshot.readFrom(in));
    }

    @Test
    void negativeWornCountFailsInsteadOfDesyncing() throws IOException {
        DataInputStream in = streamOf(prefixThroughIndexes(), ints(-3, 0));
        assertThrows(IOException.class, () -> NpcSnapshot.readFrom(in));
    }

    @Test
    void hugeAttachedCountFailsInsteadOfAllocating() throws IOException {
        DataInputStream in = streamOf(prefixThroughIndexes(), ints(0, Integer.MAX_VALUE));
        assertThrows(IOException.class, () -> NpcSnapshot.readFrom(in));
    }

    @Test
    void invalidStringLengthFails() throws IOException {
        // npcId 长度 -2 不是合法的 null 标记（-1），不得静默当 null 继续错位解析。
        DataInputStream in = streamOf(ints(-2));
        assertThrows(IOException.class, () -> NpcSnapshot.readFrom(in));
    }

    @Test
    void oversizedChunkLengthFails() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        writeString(out, "npc-1");
        writeString(out, null);
        out.writeFloat(0.0F);
        out.writeFloat(0.0F);
        out.writeFloat(0.0F);
        out.writeFloat(0.0F);
        out.writeInt(249);
        out.writeInt(64 * 1024 * 1024);
        out.flush();
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        assertThrows(IOException.class, () -> NpcSnapshot.readFrom(in));
    }
}

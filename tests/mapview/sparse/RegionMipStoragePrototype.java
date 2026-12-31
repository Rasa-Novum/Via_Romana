import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import net.rasanovum.cartography.map.terrain.*;
import net.rasanovum.cartography.map.terrain.TerrainPyramid.*;

/** In-memory backing simulates two persisted records; not a production storage implementation. */
final class RegionMipStoragePrototype {
    static final int LOCAL_BYTES = (1024 + 256 + 64) * 12 + 1024 + 128;
    interface Store {
        byte[] local(Key key);
        void local(Key key, byte[] value);
        Map<Key, byte[]> roots();
        void root(Key key, byte[] value);
    }
    record Root(long biomeRevision, long worldRevision, int[] display, Cell exact) {}
    final Store store;
    final int limit;
    final Map<Key, Root> roots = new HashMap<>();
    final LinkedHashMap<Key, byte[]> decoded = new LinkedHashMap<>(16, .75f, true);
    final TerrainPyramid.Pyramid upper = new TerrainPyramid.Pyramid(9, TerrainPyramid.MAX_LEVEL);

    RegionMipStoragePrototype(Store store, int bytes) throws IOException {
        this.store = store;
        limit = bytes / LOCAL_BYTES;
        if (limit < 1) throw new IllegalArgumentException("budget");
        for (var entry : store.roots().entrySet()) {
            Root root = readRoot(entry.getValue());
            roots.put(entry.getKey(), root);
            upper.set(entry.getKey(), root.exact());
        }
    }
    static void writeSum(DataOutputStream out, Sum s) throws IOException {
        out.writeLong(s.known());
        out.writeLong(s.r());
        out.writeLong(s.g());
        out.writeLong(s.b());
        out.writeLong(s.water());
        out.writeLong(s.observed());
        out.writeLong(s.light());
        out.writeLong(s.maxLight());
    }
    static Sum readSum(DataInputStream in) throws IOException {
        return new Sum(in.readLong(), in.readLong(), in.readLong(), in.readLong(),
                in.readLong(), in.readLong(), in.readLong(), Math.toIntExact(in.readLong()));
    }
    static byte[] rootBytes(long biomeRevision, long worldRevision, RegionMipPrototype.Region region) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeLong(biomeRevision);
        out.writeLong(worldRevision);
        for (int level = 3; level <= 4; level++) for (int value : region.mip[level]) out.writeInt(value);
        writeSum(out, region.root.biome());
        writeSum(out, region.root.resolved());
        return bytes.toByteArray();
    }
    static Root readRoot(byte[] bytes) throws IOException {
        if (bytes.length != 384) throw new IOException("root length");
        try {
            var in = new DataInputStream(new ByteArrayInputStream(bytes));
            long biomeRevision = in.readLong();
            long worldRevision = in.readLong();
            int[] display = new int[60];
            for (int i = 0; i < display.length; i++) display[i] = in.readInt();
            return new Root(biomeRevision, worldRevision, display, new Cell(readSum(in), readSum(in)));
        } catch (IllegalArgumentException error) {
            throw new IOException("root sums", error);
        }
    }
    static byte[] localBytes(RegionMipPrototype.Region region) {
        ByteBuffer buffer = ByteBuffer.allocate(LOCAL_BYTES);
        for (int level = 0; level < 3; level++) for (int word : region.mip[level]) buffer.putInt(word);
        buffer.put(region.feather);
        byte[] bits = region.complete.toByteArray();
        buffer.put(bits);
        return buffer.array();
    }
    // The real implementation must commit both values atomically and make failures invalidate the in-memory tree.
    void put(Key key, long biomeRevision, long worldRevision, RegionMipPrototype.Region region) throws IOException {
        byte[] local = localBytes(region);
        byte[] root = rootBytes(biomeRevision, worldRevision, region);
        byte[] encoded = TerrainSectionCodec.encode(1, local);
        store.local(key, encoded);
        store.root(key, root);
        roots.put(key, readRoot(root));
        upper.set(key, region.root);
        decoded.remove(key);
    }
    void remove(Key key) {
        store.local(key, null);
        store.root(key, null);
        roots.remove(key);
        decoded.remove(key);
        upper.set(key, Cell.EMPTY);
    }
    byte[] load(Key key) throws IOException {
        byte[] result = decoded.get(key);
        if (result != null) return result;
        byte[] encoded = store.local(key);
        if (encoded == null) return null;
        result = TerrainSectionCodec.decode(encoded, LOCAL_BYTES);
        if (result.length != LOCAL_BYTES) throw new IOException("local length");
        if (decoded.size() == limit) decoded.remove(decoded.keySet().iterator().next());
        decoded.put(key, result);
        return result;
    }
    int word(Key region, int level, int x, int z, int plane) throws IOException {
        Root root = roots.get(region);
        if (root == null) return 0;
        int edge = 1 << (9 - level);
        int index = (z * edge + x) * 3 + plane;
        if (level >= 7 && level <= 8) return root.display()[index + (level == 8 ? 48 : 0)];
        if (level < 4 || level > 6) throw new IllegalArgumentException("level");
        byte[] bytes = load(region);
        if (bytes == null) return 0;
        int base = level == 4 ? 0 : level == 5 ? 1024 : 1280;
        return ByteBuffer.wrap(bytes).getInt((base * 3 + index) * 4);
    }
    int feather(Key region, int x, int z) throws IOException {
        byte[] bytes = load(region);
        return bytes == null ? 0 : bytes[16128 + z * 32 + x] & 255;
    }
    boolean complete(Key region, int x, int z) throws IOException {
        byte[] bytes = load(region);
        int i = z * 32 + x;
        return bytes != null && (bytes[17152 + i / 8] & (1 << (i % 8))) != 0;
    }
}

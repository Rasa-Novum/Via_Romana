package net.rasanovum.cartography.map;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.DeflaterOutputStream;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.cartography.map.terrain.TerrainSectionCodec;

/** The high bit marks submerged terrain. Biome IDs are local to the world. */
public final class BiomePalette {
    public static final int MAX_ID = 0x7fff;
    public static final int SUBMERGED_BIT = 0x8000;
    public static final int MAX_NAME_LENGTH = 512;
    public static final int SWATCH_EDGE = 32;
    public static final int SWATCH_PIXELS = SWATCH_EDGE * SWATCH_EDGE;
    private static final byte[] EMPTY_SWATCH = new byte[0];
    private static final int MAX_COMPRESSED_SWATCH = SWATCH_PIXELS + 16;
    // Older swatches baked relief into the ground colour and must be rebuilt.
    private static final int MAGIC = 0x56524237;

    public static int idOf(short sample) {
        return sample & MAX_ID;
    }

    public static boolean isSubmerged(short sample) {
        return (sample & SUBMERGED_BIT) != 0;
    }

    public static final class Entry {
        private final ResourceLocation biome;
        private final byte fallbackMapColor;
        private final boolean aquatic;
        private final byte[] swatch;

        public Entry(ResourceLocation biome, byte fallbackMapColor, boolean aquatic) {
            this(biome, fallbackMapColor, aquatic, EMPTY_SWATCH);
        }

        public Entry(ResourceLocation biome, byte fallbackMapColor, boolean aquatic, byte[] swatch) {
            if (biome.toString().length() > MAX_NAME_LENGTH) {
                throw new IllegalArgumentException("Biome name exceeds palette limit");
            }
            if (swatch.length != 0 && swatch.length != SWATCH_PIXELS) {
                throw new IllegalArgumentException("Invalid biome swatch size");
            }
            this.biome = biome;
            this.fallbackMapColor = fallbackMapColor;
            this.aquatic = aquatic;
            this.swatch = swatch.length == 0 ? EMPTY_SWATCH : swatch.clone();
        }

        public ResourceLocation biome() {
            return biome;
        }

        public byte fallbackMapColor() {
            return fallbackMapColor;
        }

        public boolean aquatic() {
            return aquatic;
        }

        public boolean hasSwatch() {
            return swatch.length != 0;
        }

        public byte swatchColor(int x, int z) {
            return hasSwatch() ? swatch[z * SWATCH_EDGE + x] : fallbackMapColor;
        }

        int packedSwatchColor(int x, int z) {
            int packed = swatchColor(x, z) & 255;
            return packed == 0 ? fallbackMapColor & 255 : packed;
        }

        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof Entry entry && biome.equals(entry.biome)
                    && fallbackMapColor == entry.fallbackMapColor && aquatic == entry.aquatic
                    && Arrays.equals(swatch, entry.swatch);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(biome, fallbackMapColor, aquatic) + Arrays.hashCode(swatch);
        }

        public void write(DataOutput output) throws IOException {
            String name = biome.toString();
            output.writeShort(name.length());
            output.writeBytes(name);
            output.writeByte(fallbackMapColor);
            output.writeBoolean(aquatic);
            if (!hasSwatch()) {
                output.writeShort(0);
                return;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DeflaterOutputStream compressor = new DeflaterOutputStream(bytes)) {
                compressor.write(swatch);
            }
            output.writeShort(bytes.size());
            output.write(bytes.toByteArray());
        }

        public static Entry read(DataInput input) throws IOException {
            int nameLength = input.readUnsignedShort();
            if (nameLength == 0 || nameLength > MAX_NAME_LENGTH) {
                throw new IOException("Invalid biome key length");
            }
            byte[] nameBytes = new byte[nameLength];
            input.readFully(nameBytes);
            String name = new String(nameBytes, StandardCharsets.US_ASCII);
            ResourceLocation key = ResourceLocation.tryParse(name);
            if (key == null || !name.equals(key.toString())) {
                throw new IOException("Invalid biome key in palette");
            }
            byte ground = input.readByte();
            int flags = input.readUnsignedByte();
            int length = input.readUnsignedShort();
            if (flags > 1 || length > MAX_COMPRESSED_SWATCH) {
                throw new IOException("Invalid biome palette entry");
            }
            if (length == 0) {
                return new Entry(key, ground, flags == 1);
            }
            byte[] compressed = new byte[length];
            input.readFully(compressed);
            byte[] swatch = TerrainSectionCodec.inflate(compressed, 0, SWATCH_PIXELS);
            if (swatch.length != SWATCH_PIXELS) {
                throw new IOException("Invalid biome swatch size");
            }
            return new Entry(key, ground, flags == 1, swatch);
        }
    }

    private final UUID identity;
    private final Path path;
    private final Map<ResourceLocation, Integer> ids = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();
    private volatile Entry[] entries = new Entry[0];
    private long revision;
    private long savedRevision = -1;

    public BiomePalette() {
        this(UUID.randomUUID(), null);
    }

    public static BiomePalette create(Path path) {
        return new BiomePalette(UUID.randomUUID(), path);
    }

    private BiomePalette(UUID identity, Path path) {
        this.path = path;
        this.identity = identity;
    }

    public synchronized int size() {
        return entries.length;
    }

    /** Material profile revisions invalidate cached producer palettes. */
    public synchronized long revision() {
        return revision;
    }

    public int id(ResourceLocation biome) {
        return ids.getOrDefault(biome, 0);
    }

    public Entry entry(int id) {
        Entry[] current = entries;
        return id <= 0 || id > current.length ? null : current[id - 1];
    }

    public synchronized int put(Entry entry) {
        int id = id(entry.biome());
        boolean added = id == 0;
        if (added) {
            if (entries.length == MAX_ID) {
                throw new IllegalStateException("World biome palette exhausted");
            }
            id = entries.length + 1;
        } else if (entries[id - 1].equals(entry)) {
            return id;
        }
        Entry[] updated = Arrays.copyOf(entries, Math.max(entries.length, id));
        updated[id - 1] = entry;
        entries = updated;
        if (added) {
            ids.put(entry.biome(), id);
        }
        revision++;
        return id;
    }

    public static BiomePalette load(Path path) throws IOException {
        if (Files.notExists(path)) {
            return create(path);
        }
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (input.readInt() != MAGIC) {
                throw new IOException("Unknown world biome palette format");
            }
            BiomePalette palette = new BiomePalette(new UUID(input.readLong(), input.readLong()), path);
            int count = input.readUnsignedShort();
            if (count > MAX_ID) {
                throw new IOException("Too many material profiles");
            }
            Entry[] loaded = new Entry[count];
            for (int i = 0; i < count; i++) {
                Entry entry = Entry.read(input);
                if (palette.ids.putIfAbsent(entry.biome(), i + 1) != null) {
                    throw new IOException("Duplicate material profile");
                }
                loaded[i] = entry;
            }
            if (input.read() != -1) {
                throw new IOException("Trailing world biome palette data");
            }
            palette.entries = loaded;
            palette.savedRevision = palette.revision;
            return palette;
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid world biome palette", error);
        }
    }

    public void save() throws IOException {
        if (path == null) {
            return;
        }
        synchronized (writeLock) {
            Entry[] snapshot;
            long saving;
            synchronized (this) {
                saving = revision;
                if (saving == savedRevision) {
                    return;
                }
                snapshot = entries;
            }
            Files.createDirectories(path.getParent());
            Path temporary = Files.createTempFile(path.getParent(), "biome-palette-", ".tmp");
            try {
                try (FileOutputStream file = new FileOutputStream(temporary.toFile());
                        DataOutputStream output = new DataOutputStream(new BufferedOutputStream(file))) {
                    output.writeInt(MAGIC);
                    output.writeLong(identity.getMostSignificantBits());
                    output.writeLong(identity.getLeastSignificantBits());
                    output.writeShort(snapshot.length);
                    for (Entry entry : snapshot) {
                        entry.write(output);
                    }
                    output.flush();
                    file.getFD().sync();
                }
                try {
                    Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
                }
                savedRevision = saving;
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
    }
}

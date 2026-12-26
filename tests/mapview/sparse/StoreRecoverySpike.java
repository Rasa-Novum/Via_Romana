import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.*;
import java.util.*;
import org.h2.mvstore.MVStore;

final class StoreRecoverySpike {
    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args[0]);
        Files.createDirectories(dir);
        int trials = Integer.parseInt(args[1]);
        var random = new Random(751256);
        byte[] old = new byte[8192];
        random.nextBytes(old);
        byte[] value = SectionStoreSpike.encode(1, old);
        Path baseline = dir.resolve("baseline.mv");
        if (Files.exists(baseline)) throw new IOException("Existing recovery baseline");
        try (var store = SectionStoreSpike.open(baseline)) {
            var map = store.<Long, byte[]>openMap("approx");
            for (long key = 0; key < 16; key++) map.put(key, value);
            store.commit();
            store.sync();
        }
        long oldSize = Files.size(baseline);
        int rolledBack = 0;
        int recoveredNew = 0;
        for (int i = 0; i < trials; i++) {
            Path target = dir.resolve("trial-" + i + ".mv");
            Files.copy(baseline, target);
            var store = SectionStoreSpike.open(target);
            // Force appending for a precise simulated torn-tail boundary. Baseline pages must remain intact.
            store.setReuseSpace(false);
            var map = store.<Long, byte[]>openMap("approx");
            var fine = store.<Long, byte[]>openMap("fine");
            byte[] next = new byte[8192];
            random.nextBytes(next);
            byte[] encoded = SectionStoreSpike.encode(2, next);
            for (long key = 16; key < 32; key++) map.put(key, encoded);
            fine.put(1L, encoded);
            if (i % 5 == 0) {
                // Uncommitted transactions should never become visible.
                store.closeImmediately();
            } else {
                store.commit();
                store.closeImmediately();
                if (i % 5 != 1) {
                    long end = Files.size(target);
                    long cut = oldSize + random.nextLong(end - oldSize + 1);
                    try (var file = new RandomAccessFile(target.toFile(), "rw")) {
                        file.setLength(cut);
                    }
                }
            }
            try (var reopened = SectionStoreSpike.open(target)) {
                var after = reopened.<Long, byte[]>openMap("approx");
                var afterFine = reopened.<Long, byte[]>openMap("fine");
                for (long key = 0; key < 16; key++) {
                    if (!Arrays.equals(value, after.get(key))) {
                        throw new AssertionError("Lost committed section at trial " + i);
                    }
                }
                boolean committedNew = after.containsKey(16L);
                for (long key = 16; key < 32; key++) {
                    if (committedNew != after.containsKey(key) || committedNew && !Arrays.equals(encoded, after.get(key))) {
                        throw new AssertionError("Partial region transaction at trial " + i);
                    }
                }
                if (committedNew != afterFine.containsKey(1L)) throw new AssertionError("Partial section transaction");
                if (i % 5 == 0 && committedNew) throw new AssertionError("Uncommitted transaction published");
                if (i % 5 == 1 && !committedNew) throw new AssertionError("Intact commit lost");
                if (committedNew) recoveredNew++;
                else rolledBack++;
            }
            Files.delete(target);
        }
        System.out.printf("trials=%d oldCommitPreserved=%d rolledBack=%d recoveredNew=%d%n",
                trials, trials, rolledBack, recoveredNew);
    }
}

import java.util.*;
import java.util.concurrent.RejectedExecutionException;
import net.rasanovum.cartography.map.TerrainStreamQueue;

public final class TerrainStreamTest {
    public static void main(String[] args) {
        sharedBudgetAndCancellation();
        boundedQueue();
        queuedReadCancellation();
        smallSectionReadAhead();
        readFailureAfterPrefetch();
        var source = new TerrainStreamQueue.Source(0, 0, 0, 1);
        var budget = new TerrainStreamQueue.Budget(2 * TerrainStreamQueue.MAX_SECTION);
        var queue = new TerrainStreamQueue(List.of(source, source), ignored -> null,
                Runnable::run, budget);
        queue.fill();
        assert queue.complete() && queue.error == null && budget.bytes() == 0;
        System.out.println("TerrainStreamTest passed: bounded read-ahead, cancellation, missing sections, read failures");
    }

    private static void sharedBudgetAndCancellation() {
        var source = new TerrainStreamQueue.Source(0, 0, 0, 1);
        var budget = new TerrainStreamQueue.Budget(TerrainStreamQueue.MAX_SECTION);
        var first = new TerrainStreamQueue(
                List.of(source),
                ignored -> new byte[TerrainStreamQueue.MAX_SECTION],
                Runnable::run,
                budget);
        int[] submissionsWhileFull = {0};
        var second = new TerrainStreamQueue(
                List.of(source),
                ignored -> new byte[TerrainStreamQueue.MAX_SECTION],
                task -> {
                    submissionsWhileFull[0]++;
                    task.run();
                },
                budget);
        first.fill();
        for (int tick = 0; tick < 100; tick++) second.fill();
        assert submissionsWhileFull[0] == 0 : "A full shared budget repeatedly submitted a worker";
        assert second.poll() == null && budget.bytes() == TerrainStreamQueue.MAX_SECTION;
        first.cancel();
        second.fill();
        var sending = second.poll();
        assert sending != null && budget.bytes() == TerrainStreamQueue.MAX_SECTION : "Sending plane escaped the budget";
        second.cancel();
        assert budget.bytes() == TerrainStreamQueue.MAX_SECTION : "Queue cancellation released a consumer-owned plane";
        var blocked = new TerrainStreamQueue(List.of(source), ignored -> new byte[1], Runnable::run, budget);
        blocked.fill();
        assert blocked.poll() == null : "A second reader exceeded the shared budget";
        sending.close();
        sending.close();
        assert budget.bytes() == 0 : "Closing twice must release exactly once";
        blocked.fill();
        try (var resumed = blocked.poll()) {
            assert resumed != null && budget.bytes() == 1;
        }
        assert budget.bytes() == 0;

        TerrainStreamQueue[] active = new TerrainStreamQueue[1];
        active[0] = new TerrainStreamQueue(
                List.of(source),
                ignored -> {
                    active[0].cancel();
                    assert budget.bytes() == TerrainStreamQueue.MAX_SECTION : "In-flight read escaped the budget";
                    return new byte[1];
                },
                Runnable::run,
                budget);
        active[0].fill();
        assert budget.bytes() == 0 && active[0].poll() == null;

        Iterable<TerrainStreamQueue.Source> broken = () -> new Iterator<>() {
            public boolean hasNext() {
                return true;
            }

            public TerrainStreamQueue.Source next() {
                throw new IllegalStateException("Broken plan");
            }
        };
        var failure =
                new TerrainStreamQueue(broken, ignored -> new byte[1], Runnable::run, budget);
        failure.fill();
        assert failure.error != null && budget.bytes() == 0;
    }

    private static void queuedReadCancellation() {
        var source = new TerrainStreamQueue.Source(0, 0, 0, 1);
        int maxQueuedPlanes = 2 * 1024 * 1024 / TerrainStreamQueue.MAX_SECTION;
        var budget = new TerrainStreamQueue.Budget(4 * 1024 * 1024);
        var tasks = new ArrayDeque<Runnable>();
        int[] reads = {0};
        var queue = new TerrainStreamQueue(Collections.nCopies(maxQueuedPlanes + 1, source), ignored -> {
            reads[0]++;
            return new byte[TerrainStreamQueue.MAX_SECTION];
        }, tasks::add, budget);
        queue.fill();
        queue.fill();
        assert tasks.size() == 1 && budget.bytes() == TerrainStreamQueue.MAX_SECTION;
        tasks.remove().run();
        try (var sending = queue.poll()) {
            queue.fill();
            assert reads[0] == maxQueuedPlanes && sending != null && tasks.size() == 1;
            assert budget.bytes() == (maxQueuedPlanes + 1) * TerrainStreamQueue.MAX_SECTION;
            queue.cancel();
            assert budget.bytes() == 2 * TerrainStreamQueue.MAX_SECTION;
            tasks.remove().run();
            assert reads[0] == maxQueuedPlanes && queue.poll() == null && budget.bytes() == TerrainStreamQueue.MAX_SECTION;
        }
        assert budget.bytes() == 0;
    }

    private static void boundedQueue() {
        var source = new TerrainStreamQueue.Source(0, 0, 0, 1);
        var budget = new TerrainStreamQueue.Budget(4 * 1024 * 1024);
        int[] reads = {0};
        var queue = new TerrainStreamQueue(
                Collections.nCopies(128, source),
                ignored -> {
                    reads[0]++;
                    return new byte[TerrainStreamQueue.MAX_SECTION];
                },
                Runnable::run, budget);
        queue.fill();
        queue.fill();
        int maxQueuedPlanes = 2 * 1024 * 1024 / TerrainStreamQueue.MAX_SECTION;
        assert reads[0] == maxQueuedPlanes;
        assert budget.bytes() == maxQueuedPlanes * TerrainStreamQueue.MAX_SECTION;
        var sending = queue.poll();
        queue.fill();
        assert reads[0] == maxQueuedPlanes + 1 : "Polling must free space for another read";
        assert budget.bytes() == (maxQueuedPlanes + 1) * TerrainStreamQueue.MAX_SECTION;
        sending.close();
        assert budget.bytes() == maxQueuedPlanes * TerrainStreamQueue.MAX_SECTION;
        queue.cancel();
        queue.fill();
        assert reads[0] == maxQueuedPlanes + 1 && queue.poll() == null && budget.bytes() == 0;
        int[] submissions = {0};
        var retry = new TerrainStreamQueue(List.of(source), ignored -> new byte[1], job -> {
            if (submissions[0]++ == 0) throw new RejectedExecutionException();
            job.run();
        }, budget);
        retry.fill();
        assert retry.error == null && !retry.complete() && budget.bytes() == 0;
        retry.fill();
        try (var plane = retry.poll()) {
            assert plane != null && retry.complete() : "Executor pressure must retry, not strand a transfer";
        }
        assert budget.bytes() == 0;
    }

    private static void smallSectionReadAhead() {
        var sources = new ArrayList<TerrainStreamQueue.Source>();
        for (int index = 0; index < 128; index++) {
            sources.add(new TerrainStreamQueue.Source(2, index, 0, 1));
        }
        var budget = new TerrainStreamQueue.Budget(2 * 1024 * 1024);
        var tasks = new ArrayDeque<Runnable>();
        var queue = new TerrainStreamQueue(sources, ignored -> new byte[650], tasks::add, budget);
        queue.fill();
        assert tasks.size() == 1;
        tasks.remove().run();
        assert !queue.complete();
        assert budget.bytes() == sources.size() * 650 : "One worker must prefetch the entire small-section batch";
        for (var source : sources) {
            try (var sending = queue.poll()) {
                assert sending != null && sending.source().equals(source) : "Consumer stalled or sections were reordered";
                queue.fill();
                assert tasks.isEmpty() : "Consumer must not need another worker round-trip";
            }
        }
        assert queue.poll() == null && queue.complete() && queue.error == null && budget.bytes() == 0;
    }

    private static void readFailureAfterPrefetch() {
        var source = new TerrainStreamQueue.Source(0, 0, 0, 1);
        var budget = new TerrainStreamQueue.Budget(2 * 1024 * 1024);
        int[] reads = {0};
        var queue = new TerrainStreamQueue(List.of(source, source), ignored -> {
            return new byte[reads[0]++ == 0 ? 650 : 0];
        }, Runnable::run, budget);
        queue.fill();
        assert queue.error != null && budget.bytes() == 650 : "Failed read must release only its own reservation";
        queue.cancel();
        assert queue.poll() == null && budget.bytes() == 0;
    }
}

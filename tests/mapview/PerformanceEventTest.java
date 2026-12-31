import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import net.rasanovum.cartography.util.PerformanceEvent;

public class PerformanceEventTest {
    public static void main(String[] args) throws Exception {
        FlightRecorder.register(PerformanceEvent.class);
        var file = Files.createTempFile(Path.of("."), "via-romana-events-", ".jfr");
        try (var recording = new Recording()) {
            recording.enable("cartography.Operation").withThreshold(Duration.ZERO);
            recording.start();
            try (var event = PerformanceEvent.start("outer")) {
                try (var nested = PerformanceEvent.start("inner")) {
                    throw new IllegalStateException("Test exceptional close");
                } catch (IllegalStateException expected) {
                    assert expected.getMessage().equals("Test exceptional close");
                }
            }
            recording.disable("cartography.Operation");
            try (var event = PerformanceEvent.start("disabled")) {
            }
            recording.stop();
            recording.dump(file);
            var events = RecordingFile.readAllEvents(file).stream()
                    .filter(event -> event.getEventType().getName().equals("cartography.Operation"))
                    .toList();
            assert events.size() == 2 : "Only enabled operations are recorded";
            var outer = events.stream()
                    .filter(event -> event.getString("operation").equals("outer"))
                    .findFirst()
                    .orElseThrow();
            var inner = events.stream()
                    .filter(event -> event.getString("operation").equals("inner"))
                    .findFirst()
                    .orElseThrow();
            assert !inner.getStartTime().isBefore(outer.getStartTime());
            assert !inner.getEndTime().isAfter(outer.getEndTime());
            assert !outer.getDuration().isZero();
            assert outer.getThread().getJavaThreadId() == Thread.currentThread().getId();
            assert outer.getStackTrace() == null : "No stack capture overhead by default";
        } finally {
            Files.deleteIfExists(file);
        }
        System.out.println(
                "PerformanceEventTest passed: native JFR spans, nesting, exceptional close, disabled recording");
    }
}

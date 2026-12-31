package net.rasanovum.viaromana.addons.builtin.destination.teleportmap;

import java.util.UUID;
import net.rasanovum.viaromana.ViaRomana;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext;
import net.rasanovum.viaromana.api.client.travel.DestinationPickerContext.SignTiming;
import net.rasanovum.viaromana.client.gui.MapViewportController;

/** One debug opening. Only the future completion timestamp can be written off the client thread. */
@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public final class MapOpenTiming {
    private final long openedAt;
    private final SignTiming sign;
    private long scopeStartedAt;
    private long scopeReadyAt;
    private volatile long preparedAt;
    private long firstSceneAttempt;
    private long sceneReadyAt;
    private int attempts;
    private long attemptAt;
    private long beforeDrawAt;
    private long backgroundDoneAt;
    private long readiness;
    private long background;
    private long draw;

    private MapOpenTiming(long openedAt, SignTiming sign) {
        this.openedAt = openedAt;
        this.sign = sign;
    }

    public static long debugNow() {
        return ViaRomanaConfig.logging_enum == ViaRomanaConfig.LoggingEnum.DEBUG ? System.nanoTime() : 0L;
    }

    static MapOpenTiming start(DestinationPickerContext context) {
        long openedAt = debugNow();
        return openedAt == 0L ? null : new MapOpenTiming(openedAt, context.signTiming());
    }

    void startScope() {
        if (scopeStartedAt == 0) scopeStartedAt = System.nanoTime();
    }

    void scopeReady(MapViewportController viewport) {
        if (scopeReadyAt != 0) return;
        scopeReadyAt = System.nanoTime();
        if (viewport.hasScene()) preparedAt = scopeReadyAt;
        else viewport.whenScenePrepared(() -> preparedAt = System.nanoTime());
    }

    void renderAttempt(boolean hasScene) {
        attempts++;
        attemptAt = System.nanoTime();
        if (hasScene && firstSceneAttempt == 0) firstSceneAttempt = attemptAt;
        beforeDrawAt = 0;
    }

    void beforeDraw() {
        beforeDrawAt = System.nanoTime();
        if (sceneReadyAt == 0) sceneReadyAt = beforeDrawAt;
    }

    void backgroundDone() { backgroundDoneAt = System.nanoTime(); }

    void drawDone() {
        if (firstSceneAttempt == 0) return;
        long now = System.nanoTime();
        if (beforeDrawAt == 0) {
            readiness += now - attemptAt;
            return;
        }
        readiness += beforeDrawAt - attemptAt;
        background += backgroundDoneAt - beforeDrawAt;
        draw += now - backgroundDoneAt;
    }

    void log(UUID scopeId) {
        if (ViaRomanaConfig.logging_enum != ViaRomanaConfig.LoggingEnum.DEBUG) return;
        long submittedAt = System.nanoTime();
        long ready = preparedAt;
        boolean observed = ready != 0 && ready <= firstSceneAttempt;
        String interaction = sign == null
                ? ""
                : " | stages (ms): sign checks=" + ms(sign.signChecks())
                        + ", scene request=" + ms(sign.sceneRequest())
                        + ", pathfinding=" + ms(sign.pathfinding())
                        + ", destination discovery (excl. pathfinding)=" + ms(sign.discovery())
                        + " | from sign (ms): picker opened=" + ms(openedAt - sign.interactionAt())
                        + ", first visible frame submitted=" + ms(submittedAt - sign.interactionAt());
        ViaRomana.LOGGER.info("Teleport map open {} (ms from picker): scope ready={}, scene ready={}, first visible frame submitted={}{}"
                + " | opening (ms): screen setup={}, scope refresh={}, pending scene={}, render wait={},"
                + " renderer checks={}, background={}, draw={}, other={}, attempts={}",
                scopeId, ms(scopeReadyAt - openedAt), ms(sceneReadyAt - openedAt), ms(submittedAt - openedAt), interaction,
                ms(scopeStartedAt - openedAt), ms(scopeReadyAt - scopeStartedAt),
                observed ? ms(ready - scopeReadyAt) : "unknown", observed ? ms(firstSceneAttempt - ready) : "unknown",
                ms(readiness), ms(background), ms(draw), ms(submittedAt - firstSceneAttempt - readiness - background - draw), attempts);
    }

    private static double ms(long nanos) { return nanos / 1_000_000.0; }
}

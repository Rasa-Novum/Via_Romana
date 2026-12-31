package net.rasanovum.viaromana.client;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.rasanovum.rosetta.util.EntityCompat;
import net.rasanovum.rosetta.util.TextCompat;

public final class HudMessageManager {
    private static final Queue<Component> messageQueue = new ConcurrentLinkedQueue<>();
    private static final List<String> finalMessageKeys = List.of(
            "message.via_romana.cancel_charting",
            "message.via_romana.finish_charting",
            "message.via_romana.cancel_path_dimension",
            "message.via_romana.invalid_dimension");
    private static int ticksRemaining = 0;

    private static final int MESSAGE_DURATION_TICKS = 5;

    public static void queueMessage(String langKey) {
        queueMessage(Component.translatable(langKey));
    }

    private static boolean isFinalMessage(String key) {
        return key != null && finalMessageKeys.contains(key);
    }

    public static void queueMessage(Component message) {
        if (messageQueue.stream().map(TextCompat::translationKey)
                .anyMatch(HudMessageManager::isFinalMessage))
            return;

        String key = TextCompat.translationKey(message);
        if (isFinalMessage(key)) messageQueue.clear();

        boolean alreadyExists = key == null
                ? messageQueue.contains(message)
                : messageQueue.stream().anyMatch(existing -> key.equals(TextCompat.translationKey(existing)));
        if (!alreadyExists) {
            messageQueue.add(message);
        }
    }

    public static void clear() {
        messageQueue.clear();
        ticksRemaining = 0;
    }

    public static void onClientTick() {
        if (ticksRemaining > 0) {
            ticksRemaining--;
            return;
        }

        Component nextMessage = messageQueue.poll();
        if (nextMessage == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            EntityCompat.displayClientMessage(mc.player, nextMessage, true);
            ticksRemaining = MESSAGE_DURATION_TICKS;
        }
    }
}

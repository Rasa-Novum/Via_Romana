package net.rasanovum.nexus.minecraft;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.rasanovum.nexus.NetworkNode;

public interface NodeEffect<N extends NetworkNode> {
    record Context<N extends NetworkNode>(ServerPlayer player, Entity entity, ServerLevel level, N node) {}

    ResourceLocation id();

    double radius();

    default boolean appliesTo(N node) { return true; }

    default void onEnter(Context<N> context) {}

    default void onTick(Context<N> context) {}

    /** Each departing rider gets a callback even if others remain mounted. */
    default void onPlayerExit(ServerPlayer player) {}

    default void onExit(Entity entity) {}

    default void onReset(Entity entity) {
        onExit(entity);
    }

    default void clear() {}
}

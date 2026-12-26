package net.rasanovum.viaromana.addons.builtin.passive.speedboost;
import net.rasanovum.rosetta.util.RegistryCompat;
import net.rasanovum.rosetta.util.AttributeCompat;
import net.rasanovum.rosetta.util.EntityCompat;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.nexus.minecraft.NodeEffect;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.init.StatInit;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class NodeProximitySpeedEffect implements NodeEffect<Node> {
    public static final ResourceLocation ID = RegistryCompat.getLocation("via_romana:node_proximity_speed");
    public static final String MODIFIER_KEY = "viaromana:node_proximity_speed";

    private static final String CANONICAL_MODIFIER_KEY = AttributeCompat.canonicalModifierKey(MODIFIER_KEY);
    private static final int DISTANCE_THRESHOLD = 5000 * 100;

    private final Map<UUID, BlockPos> lastPathWalkPositions = new HashMap<>();

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public double radius() {
        return ViaRomanaConfig.node_distance_minimum;
    }

    @Override
    public void onEnter(NodeEffect.Context<Node> context) {
        Entity entity = context.entity();
        lastPathWalkPositions.put(context.player().getUUID(), entity.blockPosition());
        if (entity instanceof LivingEntity livingEntity) refreshSpeedModifier(livingEntity, true);
    }

    @Override
    public void onTick(NodeEffect.Context<Node> context) {
        ServerPlayer player = context.player();
        Entity entity = context.entity();
        if (entity instanceof LivingEntity livingEntity) {
            refreshSpeedModifier(livingEntity, false);
        }
        BlockPos currentPos = entity.blockPosition();
        BlockPos lastPos = lastPathWalkPositions.put(player.getUUID(), currentPos);
        if (lastPos == null || lastPos.equals(currentPos)) return;

        double distance = Math.sqrt(lastPos.distSqr(currentPos));
        var walkedStat = Stats.CUSTOM.get(StatInit.DISTANCE_WALKED);
        int previousDistance = player.getStats().getValue(walkedStat);
        player.awardStat(walkedStat, (int) (distance * 100));

        if (previousDistance < DISTANCE_THRESHOLD && player.getStats().getValue(walkedStat) >= DISTANCE_THRESHOLD) {
            EntityCompat.awardAdvancement(player, "via_romana:story/i_just_felt_like_running");
        }
    }

    @Override
    public void onPlayerExit(ServerPlayer player) {
        lastPathWalkPositions.remove(player.getUUID());
    }

    @Override
    public void onExit(Entity entity) {
        if (entity instanceof LivingEntity livingEntity) removeSpeedModifier(livingEntity);
    }

    public static void removeSpeedModifier(LivingEntity entity) {
        AttributeInstance speedAttribute = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speedAttribute != null) {
            AttributeCompat.removeModifier(speedAttribute, MODIFIER_KEY);
        }
    }

    @Override
    public void clear() {
        lastPathWalkPositions.clear();
    }

    private void refreshSpeedModifier(LivingEntity entity, boolean entering) {
        int boostPercent = ViaRomanaConfig.path_speed_boost;
        AttributeInstance speedAttribute = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speedAttribute == null || (!entering && hasExpectedSpeedModifier(speedAttribute, boostPercent))) {
            return;
        }

        AttributeCompat.removeModifier(speedAttribute, MODIFIER_KEY);
        if (boostPercent > 0) {
            AttributeModifier modifier = AttributeCompat.movementSpeedMultiplier(MODIFIER_KEY, boostPercent / 100.0D);
            speedAttribute.addTransientModifier(modifier);
        }
    }

    private static boolean hasExpectedSpeedModifier(AttributeInstance speedAttribute, int boostPercent) {
        if (boostPercent <= 0) return !AttributeCompat.hasModifier(speedAttribute, MODIFIER_KEY);
        for (AttributeModifier modifier : speedAttribute.getModifiers()) {
            if (AttributeCompat.modifierKey(modifier).equals(CANONICAL_MODIFIER_KEY)) {
                return AttributeCompat.amount(modifier) == boostPercent / 100.0D;
            }
        }
        return false;
    }

}

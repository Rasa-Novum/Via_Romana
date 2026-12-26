package net.rasanovum.viaromana.speed;

import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.rosetta.util.AttributeCompat;
import net.rasanovum.viaromana.addons.builtin.passive.speedboost.NodeProximitySpeedEffect;

public final class FieldOfViewHelper {
    private static final String PROXIMITY_MODIFIER =
            AttributeCompat.canonicalModifierKey(NodeProximitySpeedEffect.MODIFIER_KEY);

    private FieldOfViewHelper() {}

    private static boolean suppressesMovementFov(AttributeModifier modifier) {
        return PROXIMITY_MODIFIER.equals(AttributeCompat.modifierKey(modifier));
    }

    public static double movementSpeed(Player player) {
        AttributeInstance attribute = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute != null && AttributeCompat.hasModifier(attribute, NodeProximitySpeedEffect.MODIFIER_KEY)) {
            return AttributeCompat.calculateAttributeValueSkipping(attribute, FieldOfViewHelper::suppressesMovementFov);
        }
        return player.getAttributeValue(Attributes.MOVEMENT_SPEED);
    }
}

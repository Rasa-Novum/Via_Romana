package net.rasanovum.viaromana.effect;

import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffect;

//? if forge {
/*import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.ItemStack;
*///?} elif neoforge && <26.1 {
/*import java.util.Set;
import net.minecraft.world.effect.MobEffectInstance;
import net.neoforged.neoforge.common.EffectCure;
*///?}

public class TravellersFatigueEffect extends MobEffect {
    public TravellersFatigueEffect() {
        super(MobEffectCategory.HARMFUL, -1);
    }

    //? if forge {
    /*@Override
    public List<ItemStack> getCurativeItems() {
        return new ArrayList<>();
    }
    *///?} elif neoforge && <26.1 {
    /*@Override
    public void fillEffectCures(Set<EffectCure> cures, MobEffectInstance effectInstance) {
        // Travel fatigue is a cooldown, so milk and other cures must not shorten it.
    }
    *///?}

    @Override
    public String getDescriptionId() {
        return "effect.via_romana.travellers_fatigue";
    }
}

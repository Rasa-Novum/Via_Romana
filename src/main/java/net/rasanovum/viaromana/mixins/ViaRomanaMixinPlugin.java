package net.rasanovum.viaromana.mixins;

import java.util.List;
import java.util.Set;
//? if neoforge {
/*import net.neoforged.fml.loading.FMLLoader;
*///?} else if forge {
/*import net.minecraftforge.fml.loading.FMLLoader;
*///?} else {
import net.rasanovum.rosetta.loaders.Platform;
//?}
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public class ViaRomanaMixinPlugin implements IMixinConfigPlugin {
    private static final String XAERO_MIXIN_PACKAGE = "net.rasanovum.viaromana.mixins.client.xaero.";

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.startsWith(XAERO_MIXIN_PACKAGE)) {
            return isModLoaded("xaeroworldmap");
        }
        if (mixinClassName.equals("net.rasanovum.viaromana.mixins.client.TextHolderEditScreenMixin")) {
            return isModLoaded("supplementaries");
        }
        return true;
    }

    private static boolean isModLoaded(String modId) {
        //? if neoforge && >=26.1 {
        /*return FMLLoader.getCurrent().getLoadingModList().getModFileById(modId) != null;
        *///?} else if neoforge || forge {
        /*return FMLLoader.getLoadingModList().getModFileById(modId) != null;
        *///?} else {
        return Platform.INSTANCE.isModLoaded(modId);
        //?}
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}

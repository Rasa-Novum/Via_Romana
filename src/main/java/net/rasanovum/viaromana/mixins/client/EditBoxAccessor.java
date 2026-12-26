package net.rasanovum.viaromana.mixins.client;

//? if >=1.20
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

//? if <1.20 {
/*// Internal slash name avoids Rosetta's <1.20 EditBox string replacement.
@Mixin(targets = "net/minecraft/client/gui/components/EditBox")
*///?} else {
@Mixin(EditBox.class)
//?}
public interface EditBoxAccessor {
    @Accessor("displayPos")
    int viaromana$displayPos();

    @Accessor("highlightPos")
    int viaromana$highlightPos();
}

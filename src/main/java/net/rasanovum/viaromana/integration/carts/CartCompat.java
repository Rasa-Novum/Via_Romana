package net.rasanovum.viaromana.integration.carts;

//? if >=26.1 {
/*// The 26.1+ targets build without either cart API.
*///?} else if fabric {
import net.jmb19905.niftycarts.util.NiftyWorld;
//?} else if neoforge {
/*import com.jusipat.astikorcartsredux.util.NiftyWorld;
*///?} else if forge {
/*import de.mennomax.astikorcarts.world.AstikorWorld;
*///?}
import net.minecraft.world.entity.Entity;
import net.rasanovum.rosetta.loaders.Platform;

public final class CartCompat {
    //? if <26.1 {
    private static final boolean LOADED = Platform.INSTANCE.isModLoaded(
            //? if fabric {
            "niftycarts"
            //?} else if neoforge {
            /*"astikorcartsredux"
            *///?} else if forge {
            /*"astikorcarts"
            *///?}
    );
    //?}

    private CartCompat() {}

    public static boolean isLoaded() {
        //? if >=26.1 {
        /*return false;
        *///?} else {
        return LOADED;
        //?}
    }

    public static Entity getPulledCart(Entity puller) {
        //? if >=26.1 {
        /*return null;
        *///?} else if fabric || neoforge {
        var world = NiftyWorld.get(puller.level());
        return world == null ? null : world.getDrawn(puller).orElse(null);
        //?} else if forge {
        /*return AstikorWorld.get(puller.level())
                .resolve()
                .flatMap(world -> world.getDrawn(puller))
                .orElse(null);
        *///?}
    }

}

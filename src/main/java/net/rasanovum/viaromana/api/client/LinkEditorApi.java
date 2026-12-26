package net.rasanovum.viaromana.api.client;

import java.util.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.path.KeyedRegistry;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationSettings;

/** Returning to the editor preserves the draft without submitting it. */
public final class LinkEditorApi {
    public interface Context {
        Screen parent();

        BlockPos sign();

        BlockPos node();

        DestinationSettings settings();

        void useDefaultIcon(DestinationIcon icon);
    }

    public interface Page {
        ResourceLocation id();

        ResourceLocation texture();

        Component tooltip();

        default int order() {
            return 100;
        }

        default boolean visible(Context context) {
            return true;
        }

        default void initialize(Context context) {}

        void open(Context context);
    }

    private static final KeyedRegistry<Page> PAGES = new KeyedRegistry<>("link page", Page::id);

    public static void register(Page page) {
        PAGES.register(page);
    }

    public static List<Page> pages() {
        return PAGES.ordered(Comparator.comparingInt(Page::order));
    }

    private LinkEditorApi() {}
}

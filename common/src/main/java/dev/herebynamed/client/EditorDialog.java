package dev.herebynamed.client;

import dev.herebynamed.domain.RegionBook;
import net.minecraft.client.gui.screens.Screen;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Marker for screens that temporarily preserve a map's editing session. */
public interface EditorDialog {
    static Screen regionDialog(Screen parent, RegionBook.Region region, BiConsumer<String, Integer> save) {
        return new RegionDialog(parent, region, save);
    }

    static Screen deleteDialog(Screen parent, String detail, Runnable confirmed) {
        return new DeleteDialog(parent, detail, confirmed);
    }

    static Screen overwriteDialog(Screen parent, int conflicts, Consumer<Boolean> submit) {
        return new OverwriteDialog(parent, conflicts, submit);
    }

    static Screen automaticSettingsScreen(Screen parent, AutomaticRegions automatic) {
        return new AutomaticSettingsScreen(parent, automatic);
    }
}

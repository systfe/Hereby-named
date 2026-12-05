package dev.herebynamed.client;

import dev.herebynamed.domain.ChunkCell;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import xaero.map.MapProcessor;
import xaero.map.WorldMapSession;
import xaero.map.gui.GuiMap;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/** Isolated Xaero's World Map adapter; only classloaded when xaeroworldmap is present. */
public final class XaeroIntegration {
    private static final Map<MapProcessor, MapKnowledge> KNOWLEDGE = Collections.synchronizedMap(new WeakHashMap<>());
    private static MapController active;

    public static SurfaceSource surfaceSource() {
        return new SurfaceSource() {
            @Override
            public String hostId() {
                return "xaero";
            }

            @Override
            public String mapIdentity(String dimension) {
                return identity(activeProcessor(dimension), dimension);
            }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                MapProcessor processor = activeProcessor(dimension);
                return processor == null ? Sample.UNKNOWN : knowledgeFor(processor).sample(cell, load);
            }

            @Override
            public Supplier<ChunkCell> discover(String dimension) {
                MapProcessor processor = activeProcessor(dimension);
                return processor == null ? () -> null : new SurfaceDiscovery(processor)::next;
            }
        };
    }

    static SurfaceSource surfaceSource(MapProcessor processor) {
        MapKnowledge knowledge = knowledgeFor(processor);
        return new SurfaceSource() {
            @Override
            public String hostId() {
                return "xaero";
            }

            @Override
            public String mapIdentity(String dimension) {
                return identity(processor, dimension);
            }

            @Override
            public Sample sample(String dimension, ChunkCell cell, boolean load) {
                return knowledge.sample(cell, load);
            }

            @Override
            public Supplier<ChunkCell> discover(String dimension) {
                return new SurfaceDiscovery(processor)::next;
            }
        };
    }

    private static MapProcessor activeProcessor(String dimension) {
        WorldMapSession session = WorldMapSession.getCurrentSession();
        MapProcessor processor = session == null ? null : session.getMapProcessor();
        return identity(processor, dimension) == null ? null : processor;
    }

    private static String identity(MapProcessor processor, String dimension) {
        if (processor == null || dimension == null || processor.getMapWorld() == null
                || processor.getMapWorld().getCurrentDimension() == null) {
            return null;
        }
        if (!dimension.equals(processor.getMapWorld().getCurrentDimension().getDimId().location().toString())) {
            return null;
        }
        return processor.getCurrentWorldId() + "/" + processor.getCurrentMWId();
    }

    private static MapKnowledge knowledgeFor(MapProcessor processor) {
        return KNOWLEDGE.computeIfAbsent(processor, MapKnowledge::new);
    }

    public static boolean onScreenInit(Screen screen) {
        if (!(screen instanceof GuiMap map)) return false;
        if (active == null || active.screen() != map) {
            if (active != null) active.close();
            active = new MapController(map);
        }
        active.build();
        return true;
    }

    public static void onScreenRender(Screen screen, GuiGraphics context, int mouseX, int mouseY) {
        if (active != null && active.screen() == screen) {
            active.render(context, mouseX, mouseY);
        }
    }

    public static void onScreenTick(Screen screen) {
        if (active != null && active.screen() == screen) {
            active.tick();
        }
    }

    public static void onClientTick(Minecraft client, boolean tickActive) {
        if (active != null && client.screen != active.screen() && !(client.screen instanceof EditorDialog)) {
            active.close();
            active = null;
        }
        if (tickActive && active != null) {
            active.tick();
        }
    }

    public static boolean allowMouseClick(Screen screen, double x, double y, int button) {
        return active == null || active.screen() != screen || active.mouseDown(x, y, button);
    }

    public static boolean allowMouseRelease(Screen screen, double x, double y, int button) {
        return active == null || active.screen() != screen || active.mouseUp(x, y, button);
    }

    public static boolean allowKeyPress(Screen screen, int key, int modifiers) {
        return active == null || active.screen() != screen || active.key(key, modifiers);
    }

    private XaeroIntegration() {}
}

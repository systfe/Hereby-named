package dev.herebynamed.diorama;

import dev.herebynamed.client.HerebyNamedClient;

/** Registers Diorama's SurfaceSource with HerebyNamedClient across all supported loaders when Diorama is installed. */
public final class DioramaIntegration {
    private static final DioramaSurfaceSource SURFACE_SOURCE = new DioramaSurfaceSource();
    private static volatile boolean initialized;

    public static synchronized void initialize() {
        HerebyNamedClient.registerSurfaceSource(SURFACE_SOURCE);
        initialized = true;
    }

    public static DioramaSurfaceSource surfaceSource() {
        if (!initialized) initialize();
        return SURFACE_SOURCE;
    }

    public static boolean isInitialized() {
        return initialized;
    }

    private DioramaIntegration() {}
}

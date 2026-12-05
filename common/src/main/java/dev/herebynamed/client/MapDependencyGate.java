package dev.herebynamed.client;

import dev.herebynamed.platform.PlatformHelper;
import java.util.List;
import java.util.function.Predicate;

public final class MapDependencyGate {
    public static boolean hasSupportedMapMod(Predicate<String> isModLoaded) {
        if (isModLoaded == null) return false;
        return isModLoaded.test("xaeroworldmap") || isModLoaded.test("diorama");
    }

    public static boolean hasSupportedMapMod(boolean ignoredLegacyTargetFlag, Predicate<String> isModLoaded) {
        return hasSupportedMapMod(isModLoaded);
    }

    public static List<String> requiredMapModNames(boolean ignoredLegacyTargetFlag) {
        return List.of("Xaero's World Map", "Diorama");
    }

    public static List<String> requiredMapModNames() {
        return List.of("Xaero's World Map", "Diorama");
    }

    public static boolean isMissingSupportedMapMod() {
        PlatformHelper helper = PlatformHelper.get();
        return helper != null && !hasSupportedMapMod(helper::isModLoaded);
    }

    private MapDependencyGate() {}
}

package dev.herebynamed.client;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MapDependencyGateTest {
    @Test
    void allLoadersAcceptXaeroOrDioramaOrBothAndRejectMissingMapMods() {
        for (boolean legacyFlag : new boolean[]{true, false}) {
            assertTrue(MapDependencyGate.hasSupportedMapMod(legacyFlag, Set.of("xaeroworldmap")::contains));
            assertTrue(MapDependencyGate.hasSupportedMapMod(legacyFlag, Set.of("diorama")::contains));
            assertTrue(MapDependencyGate.hasSupportedMapMod(legacyFlag, Set.of("xaeroworldmap", "diorama")::contains));
            assertFalse(MapDependencyGate.hasSupportedMapMod(legacyFlag, Set.of("travelerstitles")::contains));
            assertFalse(MapDependencyGate.hasSupportedMapMod(legacyFlag, Set.<String>of()::contains));
            assertFalse(MapDependencyGate.hasSupportedMapMod(legacyFlag, null));
        }
    }

    @Test
    void requiredMapModNamesIncludeBothHostsAcrossTargets() {
        assertEquals(List.of("Xaero's World Map", "Diorama"), MapDependencyGate.requiredMapModNames(true));
        assertEquals(List.of("Xaero's World Map", "Diorama"), MapDependencyGate.requiredMapModNames(false));
        assertEquals(List.of("Xaero's World Map", "Diorama"), MapDependencyGate.requiredMapModNames());
    }
}

package dev.ringworld.client.compat;

import dev.ringworld.client.ClientRingState;
import dev.ringworld.world.RingTerrainAtlas;

/** Keeps optional DH API types out of the native renderer and dedicated server. */
public final class DhAtlasSupport {
    private static boolean enabled;

    private DhAtlasSupport() {}

    public static void initialize(boolean dhLoaded) {
        //? if dh {
        /*enabled = dhLoaded && DhTerrainSource.register();
        *///?}
    }

    public static RingTerrainAtlas select() {
        var atlas = ClientRingState.terrainAtlas();
        //? if dh {
        /*return enabled ? DhTerrainSource.select(atlas) : atlas;
        *///?} else {
        return atlas;
        //?}
    }

    public static RingTerrainAtlas displayedSource() {
        var atlas = ClientRingState.terrainAtlas();
        //? if dh {
        /*return enabled ? DhTerrainSource.displayedSource(atlas) : atlas;
        *///?} else {
        return atlas;
        //?}
    }

    public static int revision() {
        int revision = ClientRingState.terrainAtlasRevision();
        //? if dh {
        /*return enabled ? DhTerrainSource.revision(revision) : revision;
        *///?} else {
        return revision;
        //?}
    }

    public static void clear() {
        //? if dh {
        /*if (enabled) DhTerrainSource.clear();
        *///?}
    }
}

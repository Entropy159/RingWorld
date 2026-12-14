package dev.ringworld.api;

import dev.ringworld.RingWorldMod;
import net.fabricmc.loader.api.FabricLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Versioned, loader-neutral inventory of high-confidence unsupported combinations.
 */
public final class CompatIssues {
    public static final List<Conflict> CONFLICTS = List.of(
            new Conflict("vulkanmod", "Breaks ring rendering", Severity.BREAKING),
            new Conflict("canvas", "Breaks rendering", Severity.BREAKING),
            new Conflict("bobby", "Increased view distance breaks with ring looping", Severity.MAJOR),
            new Conflict("imm_ptl_core", "Rewrites internals incompatible with RingWorld", Severity.BREAKING),
            new Conflict("gravity_changer", "Gravity doesn't work with RingWorld", Severity.BREAKING),
            new Conflict("optifabric", "Breaks shader internals", Severity.BREAKING),
            new Conflict("nvidium", "Incompatible rendering system", Severity.BREAKING),
            new Conflict("immersivevfx", "Fog hides LODs and sun angle not respected", Severity.MINOR),
            new Conflict("betterclouds", "Clouds do not curve with ring and show outside bounds", Severity.MINOR)
    );
    public static final List<Conflict> MENU_LIST = new ArrayList<>();
    public static final List<Conflict> ERROR_LIST = new ArrayList<>();

    public static void check() {
        gather();
        print();
        checkBreaking();
    }

    private static void gather() {
        for (var mod : CONFLICTS) {
            if (mod.modLoaded()) {
                if (mod.severity() == Severity.BREAKING) {
                    ERROR_LIST.add(mod);
                } else {
                    MENU_LIST.add(mod);
                }
            }
        }
    }

    private static void print() {
        if (ERROR_LIST.isEmpty() && MENU_LIST.isEmpty()) {
            RingWorldMod.LOGGER.info("No incompatible mods found!");
        } else {
            RingWorldMod.LOGGER.warn("Incompatible mods found!");
            MENU_LIST.forEach(Conflict::log);
            ERROR_LIST.forEach(Conflict::log);
        }
    }

    private static void checkBreaking() {
        if (!ERROR_LIST.isEmpty()) {
            throw new RuntimeException("Some of your mods are incompatible with RingWorld! Check the logs for details.");
        }
    }

    public record Conflict(String modID, String reason, Severity severity) {
        public boolean modLoaded() {
            return FabricLoader.getInstance().isModLoaded(modID);
        }

        public String text() {
            return "Incompatible mod " + modID + ", severity " + severity.name() + ", reason: " + reason;
        }

        public void log() {
            severity.log("Mod ID: " + modID + " is incompatible (severity " + severity.name() + ") because: " + reason);
        }
    }

    public enum Severity {
        MINOR(RingWorldMod.LOGGER::warn, 0xFFFF6600),
        MAJOR(RingWorldMod.LOGGER::warn, 0xFFDD0000),
        BREAKING(RingWorldMod.LOGGER::error, 0xFF550000);

        private final Consumer<String> logger;
        private final int color;

        Severity(Consumer<String> logger, int color) {
            this.logger = logger;
            this.color = color;
        }

        public void log(String message) {
            logger.accept(message);
        }

        public int color() {
            return color;
        }
    }
}

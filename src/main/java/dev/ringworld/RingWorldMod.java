package dev.ringworld;

import dev.kikugie.fletching_table.fabric.Entrypoint;
import dev.ringworld.api.RingCompatibilityContract;
import dev.ringworld.net.RingWorldNetworking;
import dev.ringworld.server.FabricRingWorldServer;
import dev.ringworld.world.RingWorldConfig;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Entrypoint
public class RingWorldMod implements ModInitializer {
    public static final String MOD_ID = /*$ mod_id*/"ringworld";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final String VERSION = /*$ mod_version*/"1.0.0";
    public static final String MINECRAFT = /*$ minecraft*/"26.3";

    @Override
    public void onInitialize() {
        RingWorldConfig.configureDirectory(FabricLoader.getInstance().getConfigDir());
        logLoadedConflicts();
        RingWorldConfig.load();
        RingWorldNetworking.registerPayloads();
        FabricRingWorldServer.register();
    }

    public static void logLoadedConflicts() {
        var loadedModIds = FabricLoader.getInstance().getAllMods().stream()
                .map(container -> container.getMetadata().getId())
                .toList();
        for (var conflict : RingCompatibilityContract.findLoadedConflicts(loadedModIds)) {
            if (conflict.area() == RingCompatibilityContract.Area.SHADERS) {
                LOGGER.warn("RingWorld shader compatibility with {} ({}): {}.",
                        conflict.displayName(), conflict.modId(), conflict.reason());
            } else {
                LOGGER.error("Unsupported RingWorld combination detected: {} ({}): {}. "
                                + "Remove it before reporting RingWorld rendering or topology defects.",
                        conflict.displayName(), conflict.modId(), conflict.reason());
            }
        }
    }
}

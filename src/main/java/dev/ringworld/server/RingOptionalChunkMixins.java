package dev.ringworld.server;

import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

/**
 * Discover optional C2ME targets without loading or initializing their classes.
 */
public final class RingOptionalChunkMixins implements IMixinConfigPlugin {
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (!mixinClassName.contains(".mixin.c2me.")) return true;
        if (mixinClassName.endsWith(".SeededNoiseRouterMixin")) {
            return present("com.ishland.c2me.opts.dfc.common.gen.CompiledDensityFunction") || present("com.ishland.c2me.opts.dfc.common.gen.jvm.CompiledDensityFunction");
        }
        if (mixinClassName.endsWith(".CompiledDensity")) return present(targetClassName);
        return present("com.ishland.c2me.rewrites.chunksystem.common.TheChunkSystem") && present(targetClassName);
    }

    private boolean present(String name) {
        return getClass().getClassLoader().getResource(name.replace('.', '/') + ".class") != null;
    }
}

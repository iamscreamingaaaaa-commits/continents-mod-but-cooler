package com.earthloop;

import com.mojang.serialization.Codec;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;

@Mod(EarthLoop.ID)
public class EarthLoop {
    public static final String ID = "earthloop";

    /** Set when the server starts, before any terrain is made. */
    public static volatile long worldSeed;

    public EarthLoop() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        DeferredRegister<Codec<? extends ChunkGenerator>> generators =
                DeferredRegister.create(Registries.CHUNK_GENERATOR, ID);
        DeferredRegister<Codec<? extends BiomeSource>> sources =
                DeferredRegister.create(Registries.BIOME_SOURCE, ID);
        generators.register("earth", () -> EarthChunkGenerator.CODEC);
        sources.register("earth", () -> EarthBiomeSource.CODEC);
        generators.register(bus);
        sources.register(bus);
        Network.register();
    }

    private static volatile Geography cached;
    private static volatile long cachedSeed;

    public static Geography geography(int width, int depth) {
        Geography g = cached;
        long seed = worldSeed;
        if (g == null || cachedSeed != seed || g.width != width || g.depth != depth) {
            g = new Geography(seed, width, depth);
            cachedSeed = seed;
            cached = g;
        }
        return g;
    }
}

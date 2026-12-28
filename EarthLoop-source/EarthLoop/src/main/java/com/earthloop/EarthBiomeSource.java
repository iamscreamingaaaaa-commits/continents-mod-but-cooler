package com.earthloop;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

public class EarthBiomeSource extends BiomeSource {
    public static final Codec<EarthBiomeSource> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("width").forGetter(s -> s.width),
            Codec.INT.fieldOf("depth").forGetter(s -> s.depth),
            RegistryOps.retrieveGetter(Registries.BIOME)
    ).apply(i, EarthBiomeSource::new));

    private final int width, depth;
    private final Map<String, Holder<Biome>> biomes = new HashMap<>();

    public EarthBiomeSource(int width, int depth, HolderGetter<Biome> getter) {
        this.width = width;
        this.depth = depth;
        for (String name : Geography.BIOMES) {
            biomes.put(name, getter.getOrThrow(
                    ResourceKey.create(Registries.BIOME, new ResourceLocation(name))));
        }
    }

    @Override
    protected Codec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return biomes.values().stream();
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        Geography.Column c = EarthLoop.geography(width, depth).sample(x << 2, z << 2);
        return biomes.get(c.biome);
    }
}

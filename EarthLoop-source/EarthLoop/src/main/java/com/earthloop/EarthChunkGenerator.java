package com.earthloop;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public class EarthChunkGenerator extends ChunkGenerator {
    public static final Codec<EarthChunkGenerator> CODEC = RecordCodecBuilder.create(i -> i.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(g -> g.biomeSource),
            Codec.INT.fieldOf("width").forGetter(g -> g.width),
            Codec.INT.fieldOf("depth").forGetter(g -> g.depth)
    ).apply(i, EarthChunkGenerator::new));

    public final int width, depth;

    public EarthChunkGenerator(BiomeSource source, int width, int depth) {
        super(source, EarthChunkGenerator::withoutVanillaOres);
        this.width = width;
        this.depth = depth;
    }

    /** Keeps every biome feature except vanilla ore veins (we place our own). */
    private static BiomeGenerationSettings withoutVanillaOres(Holder<Biome> biome) {
        BiomeGenerationSettings original = biome.value().getGenerationSettings();
        BiomeGenerationSettings.PlainBuilder out = new BiomeGenerationSettings.PlainBuilder();
        for (int step = 0; step < original.features().size(); step++) {
            for (Holder<PlacedFeature> feature : original.features().get(step)) {
                boolean vanillaOre = feature.unwrapKey().map(k ->
                        k.location().getNamespace().equals("minecraft") && k.location().getPath()
                                .matches("ore_(coal|iron|gold|redstone|diamond|lapis|copper|emerald).*"))
                        .orElse(false);
                if (!vanillaOre) out.addFeature(step, feature);
            }
        }
        return out.build();
    }

    public Geography geography() {
        return EarthLoop.geography(width, depth);
    }

    @Override
    protected Codec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Executor executor, Blender blender,
            RandomState random, StructureManager structures, ChunkAccess chunk) {
        Geography geo = geography();
        ChunkPos cp = chunk.getPos();
        int minY = chunk.getMinBuildHeight();
        Heightmap ocean = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        Heightmap surface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);

        Geography.Column[] columns = new Geography.Column[256];
        for (int i = 0; i < 256; i++) {
            columns[i] = geo.sample(cp.getMinBlockX() + i % 16, cp.getMinBlockZ() + i / 16);
        }
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                Geography.Column c = columns[lz * 16 + lx];
                int x = cp.getMinBlockX() + lx, z = cp.getMinBlockZ() + lz;
                int wx = Geography.wrap(x, width), wz = Geography.wrap(z, depth);
                int slope = 0;
                if (lx > 0) slope = Math.max(slope, Math.abs(c.height - columns[lz * 16 + lx - 1].height));
                if (lx < 15) slope = Math.max(slope, Math.abs(c.height - columns[lz * 16 + lx + 1].height));
                if (lz > 0) slope = Math.max(slope, Math.abs(c.height - columns[lz * 16 + lx - 16].height));
                if (lz < 15) slope = Math.max(slope, Math.abs(c.height - columns[lz * 16 + lx + 16].height));
                int top = Math.max(c.height, Geography.SEA - 1);
                for (int y = minY; y <= top; y++) {
                    BlockState state;
                    if (y > c.height) state = Blocks.WATER.defaultBlockState();
                    else if (y <= minY + 1) state = Blocks.BEDROCK.defaultBlockState();
                    else if (y < c.height - 8 && y < 140 && isCave(geo, wx, y, wz)) {
                        state = y < -54 ? Blocks.LAVA.defaultBlockState() : Blocks.CAVE_AIR.defaultBlockState();
                    } else state = ground(c, y, slope);
                    if (state.isAir()) continue;
                    chunk.getSection(chunk.getSectionIndex(y)).setBlockState(lx, y & 15, lz, state, false);
                    ocean.update(lx, y, lz, state);
                    surface.update(lx, y, lz, state);
                }
            }
        }
        placeOres(geo, chunk);
        return CompletableFuture.completedFuture(chunk);
    }

    private static BlockState ground(Geography.Column c, int y, int slope) {
        int below = c.height - y;
        BlockState stone = (y < 0 ? Blocks.DEEPSLATE : Blocks.STONE).defaultBlockState();
        if (below > 4 && !c.biome.endsWith("badlands")) return stone;
        Block top = Blocks.GRASS_BLOCK, filler = Blocks.DIRT;
        String b = c.biome;
        // Cheap speckle so surfaces are not one flat material
        long speckle = Geography.mix(c.x * 341873128712L ^ c.z * 132897987541L) >>> 61;
        if (b.equals("desert")) {
            if (c.temperature > 17) {
                top = Blocks.SAND;
                filler = below < 3 ? Blocks.SAND : Blocks.SANDSTONE;
            } else {
                top = speckle < 3 ? Blocks.GRAVEL : speckle < 6 ? Blocks.COARSE_DIRT : Blocks.SAND;
                filler = Blocks.STONE;
            }
        } else if (b.endsWith("beach")) {
            top = Blocks.SAND;
            filler = Blocks.SAND;
        } else if (b.endsWith("badlands")) {
            if (below == 0 && slope < 3) return Blocks.RED_SAND.defaultBlockState();
            if (below > 60) return stone;
            Block[] bands = {Blocks.TERRACOTTA, Blocks.ORANGE_TERRACOTTA, Blocks.TERRACOTTA,
                    Blocks.RED_TERRACOTTA, Blocks.BROWN_TERRACOTTA, Blocks.WHITE_TERRACOTTA};
            return bands[Math.floorMod(y / 4, bands.length)].defaultBlockState();
        } else if (b.endsWith("ocean") || b.endsWith("river")) {
            top = b.startsWith("warm") ? Blocks.SAND : Blocks.GRAVEL;
            filler = Blocks.GRAVEL;
        } else if (b.equals("jagged_peaks") || b.equals("frozen_peaks") || b.equals("snowy_slopes")
                || c.region.endsWith("ice sheet")) {
            top = Blocks.SNOW_BLOCK;
            filler = c.region.endsWith("ice sheet") ? Blocks.PACKED_ICE : Blocks.SNOW_BLOCK;
        } else if (b.equals("stony_peaks")) {
            top = speckle < 2 ? Blocks.ANDESITE : Blocks.STONE;
            filler = Blocks.STONE;
        } else if (b.equals("mangrove_swamp")) {
            top = Blocks.MUD;
            filler = Blocks.MUD;
        }
        // Cliffs are bare rock
        if (slope > 4 && c.height > Geography.SEA + 4) return stone;
        // No grass under water
        if (top == Blocks.GRASS_BLOCK && c.height < Geography.SEA - 1) top = Blocks.DIRT;
        if (below == 0) return top.defaultBlockState();
        if (below <= 3) return filler.defaultBlockState();
        return stone;
    }

    /** Winding tunnels. Cheap value noise on wrapped coordinates, so caves loop too. */
    private boolean isCave(Geography geo, int x, int y, int z) {
        double a = value(x / 40.0, y / 24.0, z / 40.0, 1);
        if (Math.abs(a) > 0.07) return false;
        return Math.abs(value(x / 40.0, y / 24.0, z / 40.0, 2)) < 0.09;
    }

    private static double value(double x, double y, double z, int salt) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y), z0 = (int) Math.floor(z);
        double fx = x - x0, fy = y - y0, fz = z - z0;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        fz = fz * fz * (3 - 2 * fz);
        double result = 0;
        for (int i = 0; i < 8; i++) {
            int dx = i & 1, dy = i >> 1 & 1, dz = i >> 2;
            long h = EarthLoop.worldSeed + salt;
            h = Geography.mix(h ^ (x0 + dx));
            h = Geography.mix(h ^ (y0 + dy));
            h = Geography.mix(h ^ (z0 + dz));
            double v = (h >>> 11) * 0x1.0p-53 * 2 - 1;
            result += v * (dx == 1 ? fx : 1 - fx) * (dy == 1 ? fy : 1 - fy) * (dz == 1 ? fz : 1 - fz);
        }
        return result;
    }

    /** Scarce everywhere (15% of roughly vanilla), 10x-25x that for the province's ore. */
    private void placeOres(Geography geo, ChunkAccess chunk) {
        ChunkPos cp = chunk.getPos();
        int wcx = Geography.wrap(cp.getMinBlockX(), width);
        int wcz = Geography.wrap(cp.getMinBlockZ(), depth);
        Random r = new Random(Geography.mix(EarthLoop.worldSeed ^ Geography.mix(wcx * 31L + 7) ^ wcz));
        Geography.Column c = geo.sample(cp.getMinBlockX() + 8, cp.getMinBlockZ() + 8);

        for (Geography.Ore ore : Geography.Ore.values()) {
            double veins;
            int size, low, high;
            Block stoneOre, deepOre;
            switch (ore) {
                case COAL -> { veins = 30; size = 14; low = 0; high = 220; stoneOre = Blocks.COAL_ORE; deepOre = Blocks.DEEPSLATE_COAL_ORE; }
                case IRON -> { veins = 30; size = 8; low = -48; high = 120; stoneOre = Blocks.IRON_ORE; deepOre = Blocks.DEEPSLATE_IRON_ORE; }
                case COPPER -> { veins = 16; size = 10; low = -16; high = 112; stoneOre = Blocks.COPPER_ORE; deepOre = Blocks.DEEPSLATE_COPPER_ORE; }
                case GOLD -> { veins = 6; size = 7; low = -60; high = 80; stoneOre = Blocks.GOLD_ORE; deepOre = Blocks.DEEPSLATE_GOLD_ORE; }
                case REDSTONE -> { veins = 8; size = 7; low = -62; high = 16; stoneOre = Blocks.REDSTONE_ORE; deepOre = Blocks.DEEPSLATE_REDSTONE_ORE; }
                case LAPIS -> { veins = 4; size = 6; low = -40; high = 60; stoneOre = Blocks.LAPIS_ORE; deepOre = Blocks.DEEPSLATE_LAPIS_ORE; }
                case DIAMOND -> { veins = 5; size = 4; low = -62; high = 12; stoneOre = Blocks.DIAMOND_ORE; deepOre = Blocks.DEEPSLATE_DIAMOND_ORE; }
                default -> { veins = 3; size = 2; low = -16; high = 200; stoneOre = Blocks.EMERALD_ORE; deepOre = Blocks.DEEPSLATE_EMERALD_ORE; }
            }
            // Under tall ground these ores reach up into it, with extra veins to keep the same density
            boolean reachesPeaks = ore == Geography.Ore.COAL || ore == Geography.Ore.IRON
                    || ore == Geography.Ore.COPPER || ore == Geography.Ore.GOLD || ore == Geography.Ore.EMERALD;
            if (reachesPeaks && c.height > high) {
                veins *= (double) (c.height - low) / (high - low);
                high = c.height;
            }
            double expected = veins * 0.15 * (ore == c.richOre ? c.boost : 1);
            int count = (int) expected + (r.nextDouble() < expected % 1 ? 1 : 0);
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            for (int i = 0; i < count; i++) {
                int x = r.nextInt(16), z = r.nextInt(16), y = low + r.nextInt(high - low);
                for (int n = 0; n < size; n++) {
                    pos.set(cp.getMinBlockX() + x, y, cp.getMinBlockZ() + z);
                    BlockState old = chunk.getBlockState(pos);
                    if (old.is(Blocks.STONE)) chunk.setBlockState(pos, stoneOre.defaultBlockState(), false);
                    else if (old.is(Blocks.DEEPSLATE)) chunk.setBlockState(pos, deepOre.defaultBlockState(), false);
                    switch (r.nextInt(3)) {
                        case 0 -> x = Math.max(0, Math.min(15, x + (r.nextBoolean() ? 1 : -1)));
                        case 1 -> y += r.nextBoolean() ? 1 : -1;
                        default -> z = Math.max(0, Math.min(15, z + (r.nextBoolean() ? 1 : -1)));
                    }
                }
            }
        }
    }

    @Override
    public void buildSurface(WorldGenRegion region, StructureManager structures, RandomState random, ChunkAccess chunk) {
        // Surface blocks are already placed in fillFromNoise
    }

    @Override
    public void applyCarvers(WorldGenRegion region, long seed, RandomState random, BiomeManager biomes,
            StructureManager structures, ChunkAccess chunk, GenerationStep.Carving step) {
        // Caves are already made in fillFromNoise
    }

    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
        ChunkPos pos = region.getCenter();
        Holder<Biome> biome = region.getBiome(pos.getWorldPosition().atY(region.getMaxBuildHeight() - 1));
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
        random.setDecorationSeed(region.getSeed(), pos.getMinBlockX(), pos.getMinBlockZ());
        NaturalSpawner.spawnMobsForChunkGeneration(region, biome, pos, random);
    }

    @Override
    public int getGenDepth() {
        return Geography.HEIGHT;
    }

    @Override
    public int getSeaLevel() {
        return Geography.SEA;
    }

    @Override
    public int getMinY() {
        return Geography.MIN_Y;
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random) {
        Geography.Column c = geography().sample(x, z);
        boolean ignoresWater = type == Heightmap.Types.OCEAN_FLOOR || type == Heightmap.Types.OCEAN_FLOOR_WG;
        return (ignoresWater ? c.height : Math.max(c.height, Geography.SEA - 1)) + 1;
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor level, RandomState random) {
        Geography.Column c = geography().sample(x, z);
        BlockState[] states = new BlockState[level.getHeight()];
        for (int i = 0; i < states.length; i++) {
            int y = level.getMinBuildHeight() + i;
            if (y <= c.height) states[i] = ground(c, y, 0);
            else if (y < Geography.SEA) states[i] = Blocks.WATER.defaultBlockState();
            else states[i] = Blocks.AIR.defaultBlockState();
        }
        return new NoiseColumn(level.getMinBuildHeight(), states);
    }

    @Override
    public void addDebugScreenInfo(List<String> lines, RandomState random, BlockPos pos) {
        Geography.Column c = geography().sample(pos.getX(), pos.getZ());
        lines.add(String.format("EarthLoop %s | temp %.0fC water %.2f fertility %.2f rich %s",
                c.region, c.temperature, c.moisture, c.fertility, c.richOre));
    }
}

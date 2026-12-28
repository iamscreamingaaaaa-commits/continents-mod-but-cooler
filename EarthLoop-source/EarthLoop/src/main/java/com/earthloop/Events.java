package com.earthloop;

import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = EarthLoop.ID)
public class Events {

    @SubscribeEvent
    public static void onServerStart(ServerAboutToStartEvent event) {
        EarthLoop.worldSeed = event.getServer().getWorldData().worldGenOptions().seed();
    }

    private static EarthChunkGenerator earth(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof EarthChunkGenerator g ? g : null;
    }

    /** Walk off one edge, arrive on the other. */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        EarthChunkGenerator gen = earth(player.serverLevel());
        if (gen == null) return;

        Entity root = player.getRootVehicle();
        double x = root.getX(), z = root.getZ();
        double newX = wrap(x, gen.width), newZ = wrap(z, gen.depth);
        if (newX == x && newZ == z) return;

        if (root == player) {
            player.teleportTo(newX, player.getY(), newZ);
        } else { // boat, horse, minecart
            player.stopRiding();
            root.teleportTo(newX, root.getY(), newZ);
            player.teleportTo(newX, root.getY(), newZ);
            player.startRiding(root, true);
        }
    }

    private static double wrap(double v, int size) {
        double half = size / 2.0;
        if (v >= half) return v - size;
        if (v < -half) return v + size;
        return v;
    }

    /** Spawn new worlds on temperate, farmable land instead of mid-ocean. */
    @SubscribeEvent
    public static void onCreateSpawn(LevelEvent.CreateSpawnPosition event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        EarthChunkGenerator gen = earth(level);
        if (gen == null) return;
        Geography geo = gen.geography();
        java.util.Random r = new java.util.Random(level.getSeed());
        // Prefer farmable land with mountains within walking distance
        Geography.Column fallback = null;
        for (int i = 0; i < 40000; i++) {
            int x = r.nextInt(gen.width) - gen.width / 2;
            int z = (int) (gen.depth * (0.12 + r.nextDouble() * 0.14)) * (r.nextBoolean() ? 1 : -1);
            Geography.Column c = geo.compute(x, z);
            if (c.height <= Geography.SEA + 1 || c.mountain > 0.15 || c.fertility < 0.45) continue;
            if (fallback == null) fallback = c;
            boolean mountains = false;
            for (int k = 0; k < 8 && !mountains; k++) {
                double angle = k * Math.PI / 4;
                mountains = geo.compute(x + (int) (Math.cos(angle) * 6000),
                        z + (int) (Math.sin(angle) * 6000)).mountain > 0.4;
            }
            if (mountains) {
                fallback = c;
                break;
            }
        }
        if (fallback != null) {
            event.getSettings().setSpawn(new BlockPos(fallback.x, fallback.height + 1, fallback.z), 0);
            event.setCanceled(true);
        }
    }

    /** Poor land grows slowly. Watered farmland and bone meal help. */
    @SubscribeEvent
    public static void onCropGrow(BlockEvent.CropGrowEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        EarthChunkGenerator gen = earth(level);
        if (gen == null) return;
        BlockPos pos = event.getPos();
        double chance = gen.geography().sample(pos.getX(), pos.getZ()).fertility;
        BlockState soil = level.getBlockState(pos.below());
        if (soil.hasProperty(FarmBlock.MOISTURE) && soil.getValue(FarmBlock.MOISTURE) == 7) {
            chance += (1 - chance) * 0.5;
        }
        if (level.random.nextDouble() > chance) event.setResult(Event.Result.DENY);
    }

    /** /earthloop shows what kind of land you are standing on. */
    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("earthloop").executes(ctx -> {
            EarthChunkGenerator gen = earth(ctx.getSource().getLevel());
            if (gen == null) {
                ctx.getSource().sendFailure(Component.literal("This is not an Earth Loop world."));
                return 0;
            }
            BlockPos pos = BlockPos.containing(ctx.getSource().getPosition());
            Geography.Column c = gen.geography().sample(pos.getX(), pos.getZ());
            String text = String.format("%s (%s) | %.0f C | water %.0f%% | farming %.0f%% | rich in %s",
                    c.region, c.biome.replace('_', ' '), c.temperature, c.moisture * 100, c.fertility * 100,
                    c.richOre == null ? "nothing" : c.richOre.name().toLowerCase() + String.format(" (%.0fx)", c.boost));
            ctx.getSource().sendSuccess(() -> Component.literal(text), false);
            return 1;
        }));
    }
}

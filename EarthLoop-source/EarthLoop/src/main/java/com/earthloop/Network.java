package com.earthloop;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Tells the player's game what it needs to draw the map. */
@Mod.EventBusSubscriber(modid = EarthLoop.ID)
public class Network {
    /** width 0 means "this dimension has no Earth map". */
    public record WorldInfo(long seed, int width, int depth) {}

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(EarthLoop.ID, "main"), () -> "1", "1"::equals, "1"::equals);

    public static void register() {
        CHANNEL.registerMessage(0, WorldInfo.class,
                (msg, buf) -> {
                    buf.writeLong(msg.seed());
                    buf.writeInt(msg.width());
                    buf.writeInt(msg.depth());
                },
                buf -> new WorldInfo(buf.readLong(), buf.readInt(), buf.readInt()),
                (msg, context) -> {
                    context.get().enqueueWork(() ->
                            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientMap.receive(msg)));
                    context.get().setPacketHandled(true);
                });
    }

    private static void send(net.minecraft.world.entity.player.Player entity) {
        if (!(entity instanceof ServerPlayer player)) return;
        WorldInfo info = player.serverLevel().getChunkSource().getGenerator() instanceof EarthChunkGenerator g
                ? new WorldInfo(EarthLoop.worldSeed, g.width, g.depth)
                : new WorldInfo(0, 0, 0);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), info);
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        send(event.getEntity());
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        send(event.getEntity());
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        send(event.getEntity());
    }
}

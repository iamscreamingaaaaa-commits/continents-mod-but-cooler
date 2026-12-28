package com.earthloop;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Client side: M key, settings, and which chunks have been explored. */
@Mod.EventBusSubscriber(modid = EarthLoop.ID, value = Dist.CLIENT)
public class ClientMap {
    static final KeyMapping KEY = new KeyMapping(
            "key.earthloop.map", InputConstants.KEY_M, "key.categories.earthloop");

    static Geography geography;
    static Set<Long> explored = ConcurrentHashMap.newKeySet();
    static boolean enabled = false, fog = true;
    static int version;

    private static Path exploredFile;
    private static int ticks;
    private static boolean changed;

    @Mod.EventBusSubscriber(modid = EarthLoop.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static class Keys {
        @SubscribeEvent
        public static void register(RegisterKeyMappingsEvent event) {
            event.register(KEY);
        }
    }

    private static Path folder() {
        return FMLPaths.CONFIGDIR.get().resolve("earthloop");
    }

    static void receive(Network.WorldInfo info) {
        save();
        loadSettings();
        MapTiles.clear();
        version++;
        explored = ConcurrentHashMap.newKeySet();
        exploredFile = null;
        geography = null;
        if (info.width() == 0) return;

        geography = new Geography(info.seed(), info.width(), info.depth());
        Minecraft mc = Minecraft.getInstance();
        String where = mc.getSingleplayerServer() != null
                ? mc.getSingleplayerServer().getWorldData().getLevelName()
                : mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "server";
        exploredFile = folder().resolve(where.replaceAll("[^A-Za-z0-9._-]", "_")
                + "-" + info.seed() + "-" + info.width() + ".explored");
        if (Files.exists(exploredFile)) {
            try (DataInputStream in = new DataInputStream(Files.newInputStream(exploredFile))) {
                for (int i = in.readInt(); i > 0; i--) explored.add(in.readLong());
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    static long key(int chunkX, int chunkZ) {
        return (long) chunkX << 32 | (chunkZ & 0xFFFFFFFFL);
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        while (KEY.consumeClick()) {
            if (mc.screen == null) mc.setScreen(new MapScreen());
        }
        Geography geo = geography;
        if (geo == null || mc.player == null || ++ticks % 10 != 0) return;

        // Exploration is recorded even while fog or the map is switched off
        int radius = Math.min(8, mc.options.getEffectiveRenderDistance());
        boolean found = false;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                int x = Geography.wrap(mc.player.getBlockX() + dx * 16, geo.width);
                int z = Geography.wrap(mc.player.getBlockZ() + dz * 16, geo.depth);
                found |= explored.add(key(x >> 4, z >> 4));
            }
        }
        if (found) {
            changed = true;
            version++;
        }
        if (ticks % 600 == 0) save();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        save();
        MapTiles.clear();
        geography = null;
        exploredFile = null;
        explored = ConcurrentHashMap.newKeySet();
    }

    private static void save() {
        if (exploredFile == null || !changed) return;
        try {
            Files.createDirectories(folder());
            Long[] all = explored.toArray(new Long[0]);
            try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(exploredFile))) {
                out.writeInt(all.length);
                for (long value : all) out.writeLong(value);
            }
            changed = false;
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void loadSettings() {
        Path file = folder().resolve("map.properties");
        if (!Files.exists(file)) return;
        try (Reader in = Files.newBufferedReader(file)) {
            Properties p = new Properties();
            p.load(in);
            enabled = Boolean.parseBoolean(p.getProperty("enabled", "false"));
            fog = Boolean.parseBoolean(p.getProperty("fog", "true"));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    static void saveSettings() {
        try {
            Files.createDirectories(folder());
            try (Writer out = Files.newBufferedWriter(folder().resolve("map.properties"))) {
                Properties p = new Properties();
                p.setProperty("enabled", String.valueOf(enabled));
                p.setProperty("fog", String.valueOf(fog));
                p.store(out, "Earth Loop map");
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}

package com.earthloop;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Map squares are drawn once in the background and kept, so zooming, panning
 * and reopening the map do not redraw them. Call only from the render thread.
 */
final class MapTiles {
    static final int SIZE = 128;
    private static final int LIMIT = 400;

    record Key(int level, int x, int z) {}

    static final class Tile {
        int[] colors;
        DynamicTexture texture;
        ResourceLocation id;
        int fogVersion = -1;
        boolean fogged;
        long fogTime;
    }

    private record Done(Key key, int[] colors, int generation) {}

    private static final LinkedHashMap<Key, Tile> tiles = new LinkedHashMap<>(512, 0.75f, true);
    private static final Set<Key> working = new HashSet<>();
    private static final ConcurrentLinkedQueue<Done> done = new ConcurrentLinkedQueue<>();
    private static final ExecutorService pool = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "Earth Loop map");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static int generation, names;

    static void clear() {
        generation++;
        tiles.values().forEach(MapTiles::release);
        tiles.clear();
        working.clear();
        done.clear();
    }

    private static void release(Tile tile) {
        if (tile.id != null) Minecraft.getInstance().getTextureManager().release(tile.id);
    }

    /** Collect finished squares. */
    static void update() {
        Done d;
        while ((d = done.poll()) != null) {
            if (d.generation() != generation) continue;
            working.remove(d.key());
            Tile tile = new Tile();
            tile.colors = d.colors();
            tiles.put(d.key(), tile);
        }
        Iterator<Map.Entry<Key, Tile>> oldest = tiles.entrySet().iterator();
        while (tiles.size() > LIMIT && oldest.hasNext()) {
            release(oldest.next().getValue());
            oldest.remove();
        }
    }

    static boolean busy() {
        return !working.isEmpty();
    }

    static void request(Geography geo, Key key) {
        if (working.size() >= 4 || tiles.containsKey(key) || working.contains(key)) return;
        working.add(key);
        int current = generation;
        pool.execute(() -> {
            try {
                done.add(new Done(key, draw(geo, key), current));
            } catch (Throwable e) {
                e.printStackTrace();
            }
        });
    }

    private static int[] draw(Geography geo, Key key) {
        int bpp = 1 << key.level();
        int[] colors = new int[SIZE * SIZE];
        int[] above = new int[SIZE + 1];
        // One extra row and column on the north-west side, for the shading
        for (int pz = -1; pz < SIZE; pz++) {
            int northWest = 0;
            for (int px = -1; px < SIZE; px++) {
                int x = (int) (((long) key.x() * SIZE + px) * bpp + bpp / 2);
                int z = (int) (((long) key.z() * SIZE + pz) * bpp + bpp / 2);
                Geography.Column c = geo.compute(x, z);
                int previous = above[px + 1];
                if (px >= 0 && pz >= 0) colors[pz * SIZE + px] = MapColors.color(c, northWest, bpp);
                above[px + 1] = c.height;
                northWest = previous;
            }
        }
        return colors;
    }

    /** The tile's texture if it has been drawn, with fog of war applied. */
    static Tile get(Geography geo, Key key) {
        Tile tile = tiles.get(key);
        if (tile == null) return null;
        boolean fog = ClientMap.fog;
        long now = System.currentTimeMillis();
        boolean stale = tile.texture == null || tile.fogged != fog
                || fog && tile.fogVersion != ClientMap.version && now - tile.fogTime > 500;
        if (stale) paint(geo, key, tile, fog, now);
        return tile;
    }

    private static void paint(Geography geo, Key key, Tile tile, boolean fog, long now) {
        if (tile.texture == null) {
            tile.texture = new DynamicTexture(SIZE, SIZE, false);
            tile.id = Minecraft.getInstance().getTextureManager().register("earthloop_tile_" + names++, tile.texture);
        }
        int bpp = 1 << key.level();
        double originX = (double) key.x() * SIZE * bpp, originZ = (double) key.z() * SIZE * bpp;
        boolean[] seen = null;
        if (fog && bpp > 16) {
            // Far out, an explored chunk is smaller than a pixel: still show it
            seen = new boolean[SIZE * SIZE];
            for (long value : ClientMap.explored) {
                double dx = Math.floorMod((long) ((int) (value >> 32) * 16 + 8 - originX), (long) geo.width);
                double dz = Math.floorMod((long) ((int) value * 16 + 8 - originZ), (long) geo.depth);
                int px = (int) (dx / bpp), pz = (int) (dz / bpp);
                if (px < SIZE && pz < SIZE) seen[pz * SIZE + px] = true;
            }
        }
        NativeImage image = tile.texture.getPixels();
        for (int i = 0; i < SIZE * SIZE; i++) {
            boolean visible = !fog;
            if (!visible) {
                if (seen != null) visible = seen[i];
                else {
                    int x = Geography.wrap((int) (originX + (i % SIZE) * bpp + bpp / 2), geo.width);
                    int z = Geography.wrap((int) (originZ + (i / SIZE) * bpp + bpp / 2), geo.depth);
                    visible = ClientMap.explored.contains(ClientMap.key(x >> 4, z >> 4));
                }
            }
            int rgb = visible ? tile.colors[i] : 0;
            // NativeImage wants alpha, blue, green, red
            image.setPixelRGBA(i % SIZE, i / SIZE,
                    0xFF000000 | (rgb & 0xFF) << 16 | (rgb & 0xFF00) | (rgb >> 16 & 0xFF));
        }
        tile.texture.upload();
        tile.fogged = fog;
        tile.fogVersion = ClientMap.version;
        tile.fogTime = now;
    }
}

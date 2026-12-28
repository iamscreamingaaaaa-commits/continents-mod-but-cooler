package com.earthloop;

/** Turns terrain into map pixels. No Minecraft imports. */
public final class MapRender {
    /** Explored land is remembered in squares of this many blocks. */
    public static final int CELL = 32;

    public static double wrap(double v, double size) {
        return v - size * Math.floor((v + size / 2) / size);
    }

    /** Marks the pixels that an explored cell covers (always at least one). */
    public static void reveal(boolean[] mask, int w, int h, double cx, double cz, double bpp,
            int cellX, int cellZ, int worldW, int worldD) {
        double dx = wrap((cellX + 0.5) * CELL - cx, worldW);
        double dz = wrap((cellZ + 0.5) * CELL - cz, worldD);
        int x0 = (int) Math.floor((dx - CELL / 2.0) / bpp + w / 2.0);
        int z0 = (int) Math.floor((dz - CELL / 2.0) / bpp + h / 2.0);
        int x1 = Math.max(x0 + 1, (int) Math.floor((dx + CELL / 2.0) / bpp + w / 2.0));
        int z1 = Math.max(z0 + 1, (int) Math.floor((dz + CELL / 2.0) / bpp + h / 2.0));
        for (int z = Math.max(0, z0); z < Math.min(h, z1); z++) {
            for (int x = Math.max(0, x0); x < Math.min(w, x1); x++) mask[z * w + x] = true;
        }
    }

    /** RGB bytes, row by row. A null mask means no fog. */
    public static byte[] render(Geography geo, int w, int h, double cx, double cz, double bpp, boolean[] mask) {
        byte[] out = new byte[w * h * 3];
        for (int pz = 0; pz < h; pz++) {
            int previous = Integer.MIN_VALUE;
            for (int px = 0; px < w; px++) {
                int i = pz * w + px;
                if (mask != null && !mask[i]) {
                    previous = Integer.MIN_VALUE;
                    continue;
                }
                int x = (int) Math.floor(cx + (px + 0.5 - w / 2.0) * bpp);
                int z = (int) Math.floor(cz + (pz + 0.5 - h / 2.0) * bpp);
                Geography.Column c = geo.sample(x, z);
                int rgb = color(c.biome);
                double shade = 1;
                if (c.biome.endsWith("ocean") || c.biome.endsWith("river")) {
                    shade = 0.7 + 0.3 * Math.max(0, Math.min(1, (c.height - 25) / 38.0));
                } else {
                    if (previous != Integer.MIN_VALUE) shade += Math.max(-0.25, Math.min(0.25, (c.height - previous) * 0.02));
                    shade += Math.max(0, c.height - 90) * 0.0015;
                }
                previous = c.height;
                out[i * 3] = channel(rgb >> 16, shade);
                out[i * 3 + 1] = channel(rgb >> 8, shade);
                out[i * 3 + 2] = channel(rgb, shade);
            }
        }
        return out;
    }

    private static byte channel(int value, double shade) {
        return (byte) Math.max(0, Math.min(255, (int) ((value & 255) * shade)));
    }

    private static int color(String biome) {
        if (biome.endsWith("frozen_ocean")) return 0x9DB9D9;
        if (biome.endsWith("warm_ocean") || biome.endsWith("lukewarm_ocean")) return 0x2E86C1;
        if (biome.endsWith("ocean")) return 0x24578F;
        return switch (biome) {
            case "river" -> 0x3F8FD2;
            case "frozen_river", "ice_spikes" -> 0xBFD9F0;
            case "beach" -> 0xE3D59A;
            case "snowy_beach", "snowy_plains" -> 0xE8EEF2;
            case "frozen_peaks", "snowy_slopes" -> 0xF7FAFC;
            case "stony_peaks" -> 0x8D8D8D;
            case "grove", "snowy_taiga" -> 0x8FAE9E;
            case "taiga", "old_growth_spruce_taiga" -> 0x3E6B4F;
            case "windswept_forest" -> 0x6F8266;
            case "meadow" -> 0x8FC46B;
            case "plains" -> 0x8DB550;
            case "forest" -> 0x4E8C38;
            case "birch_forest" -> 0x6FA05A;
            case "dark_forest" -> 0x2F5E27;
            case "swamp", "mangrove_swamp" -> 0x55663B;
            case "desert" -> 0xE5C97B;
            case "badlands" -> 0xC0662F;
            case "savanna" -> 0xBDB25A;
            case "sparse_jungle" -> 0x5FA32B;
            case "jungle" -> 0x2E8218;
            default -> 0x808080;
        };
    }
}

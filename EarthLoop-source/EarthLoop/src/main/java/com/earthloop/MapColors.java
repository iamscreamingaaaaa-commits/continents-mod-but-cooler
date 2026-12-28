package com.earthloop;

/** Pure math: the map colour (0xRRGGBB) of a column. */
public final class MapColors {
    public static int color(Geography.Column c, int heightNorthWest, int blocksPerPixel) {
        String b = c.biome;
        boolean water = b.endsWith("ocean") || b.endsWith("river");
        int rgb;
        if (b.endsWith("frozen_ocean") || b.equals("frozen_river")) rgb = 0x9DBDD8;
        else if (water) {
            double d = Math.max(0, Math.min(1, (Geography.SEA - c.height) / 90.0));
            rgb = mix(0x4F97D6, 0x0B234A, d);
        } else rgb = switch (b) {
            case "beach" -> 0xE6D9A2;
            case "desert" -> c.temperature > 17 ? 0xDDC878 : 0xBBA57E;
            case "badlands" -> 0xB8663A;
            case "wooded_badlands" -> 0x9C6B3C;
            case "savanna" -> 0xAFAA52;
            case "plains" -> 0x86B455;
            case "meadow" -> 0x8FAF6A;
            case "forest" -> 0x4C8A38;
            case "birch_forest" -> 0x679B52;
            case "dark_forest" -> 0x2F5A28;
            case "sparse_jungle" -> 0x4FA032;
            case "jungle" -> 0x2B7A1E;
            case "swamp", "mangrove_swamp" -> 0x54663C;
            case "taiga", "old_growth_spruce_taiga", "windswept_forest" -> 0x40705A;
            case "snowy_taiga", "grove" -> 0x8AA89A;
            case "snowy_plains", "snowy_beach", "ice_spikes" -> 0xE4ECEE;
            case "jagged_peaks", "frozen_peaks", "snowy_slopes" -> 0xF5F8FA;
            case "stony_peaks" -> 0x8E867C;
            default -> 0x777777;
        };
        if (!water && c.height > 130 && c.temperature > -1) {
            rgb = mix(rgb, 0x8A7E72, Math.min(0.8, (c.height - 130) / 200.0));
        }
        // Light from the north-west gives the land its shape at every zoom
        double shade = (c.height - heightNorthWest) / (14.0 + blocksPerPixel * 1.1);
        shade = Math.max(-0.4, Math.min(0.35, shade * (water ? 0.4 : 1)));
        return shade >= 0 ? mix(rgb, 0xFFFFFF, shade) : mix(rgb, 0x000000, -shade);
    }

    private static int mix(int a, int b, double t) {
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t);
        int g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }
}

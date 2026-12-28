package com.earthloop;

/**
 * Pure math (no Minecraft imports). Everything repeats every width x depth blocks.
 * North is -Z. Tectonic plates decide mountains, trenches and rifts; latitude,
 * wind and mountains decide climate.
 */
public final class Geography {
    public static final int SEA = 63;
    public static final int MIN_Y = -64;
    public static final int HEIGHT = 768;

    public static final String[] BIOMES = {
            "frozen_ocean", "cold_ocean", "ocean", "warm_ocean", "deep_frozen_ocean", "deep_cold_ocean",
            "deep_ocean", "deep_lukewarm_ocean", "river", "frozen_river", "beach", "snowy_beach",
            "jagged_peaks", "frozen_peaks", "stony_peaks", "snowy_slopes", "grove", "badlands", "wooded_badlands",
            "windswept_forest", "meadow", "ice_spikes", "snowy_plains", "snowy_taiga", "plains", "taiga",
            "old_growth_spruce_taiga", "forest", "birch_forest", "swamp", "dark_forest", "desert", "savanna",
            "sparse_jungle", "mangrove_swamp", "jungle"};

    public enum Ore { COAL, IRON, COPPER, GOLD, REDSTONE, LAPIS, DIAMOND, EMERALD }

    public static final class Column {
        public int x, z, height;
        public String biome, region;
        public double temperature, moisture, mountain, fertility, boost, latitude;
        public Ore richOre;
    }

    /** Plate boundary features at one point, each 0..1. */
    private static final class Tectonics {
        double collision, plateau, foreland, andes, arc, trench, rift, shoulder, ridge, bias;

        double range() {
            return Math.max(collision, andes);
        }
    }

    public final int width, depth;
    private final long seed;
    private static final int PX = 8, PZ = 4;
    private final double[][] plates = new double[PX * PZ][5]; // x, z, moveX, moveZ, continental
    private final double cell;
    private final ThreadLocal<Column[]> cache = ThreadLocal.withInitial(() -> new Column[8192]);

    public Geography(long seed, int width, int depth) {
        this.seed = seed;
        this.width = width;
        this.depth = depth;
        this.cell = (double) width / PX;
        for (int i = 0; i < PX * PZ; i++) {
            long h = mix(seed ^ mix(i + 911));
            plates[i][0] = (i % PX + 0.15 + 0.7 * unit(h)) * width / PX;
            plates[i][1] = (i / PX + 0.15 + 0.7 * unit(mix(h + 1))) * depth / PZ;
            double angle = unit(mix(h + 2)) * Math.PI * 2;
            double speed = 0.5 + unit(mix(h + 3));
            plates[i][2] = Math.cos(angle) * speed;
            plates[i][3] = Math.sin(angle) * speed;
            plates[i][4] = unit(mix(h + 4)) < 0.45 ? 1 : 0;
        }
    }

    public static int wrap(int v, int size) {
        return Math.floorMod(v + size / 2, size) - size / 2;
    }

    /** Cached lookup for world generation, which asks for the same column many times. */
    public Column sample(int x, int z) {
        x = wrap(x, width);
        z = wrap(z, depth);
        Column[] table = cache.get();
        int slot = (int) (mix(x * 0x9E3779B9L ^ z) & 8191);
        Column c = table[slot];
        if (c == null || c.x != x || c.z != z) {
            c = compute(x, z);
            table[slot] = c;
        }
        return c;
    }

    public Column compute(int x, int z) {
        x = wrap(x, width);
        z = wrap(z, depth);
        Column c = new Column();
        c.x = x;
        c.z = z;

        // Warp the coordinates so plates and coasts are irregular
        double wx = x + fbm(x, z, cell * 0.8, 9, 11) * cell * 0.55;
        double wz = z + fbm(x, z, cell * 0.8, 9, 12) * cell * 0.55;
        Tectonics t = tectonics(wx, wz);

        double continent = fbm(wx, wz, width / 11.0, 16, 1) * 0.75 + t.bias - 0.035;
        boolean land = continent > 0;
        double inland = smooth(continent / 0.05);

        double rough = ridged(x, z, 3200, 6, 5);
        double old = smooth(1 - Math.abs(fbm(wx, wz, cell * 0.35, 6, 2)) / 0.025) * (1 - t.range());
        double river = Math.abs(fbm(x, z, 6000, 5, 3));
        double h;
        double mountain = 0;
        boolean channel = false;
        double floodplain = 0;

        if (land) {
            h = 65 + inland * 6 + fbm(x, z, 40000, 4, 9) * 34 * inland + fbm(x, z, 700, 4, 4) * 18 * inland;
            double range = t.range() * inland;
            h += range * (70 + 500 * rough);
            h += old * inland * (20 + 120 * rough);
            mountain = Math.max(range, old * 0.5);

            double plateau = t.plateau * inland * (1 - range);
            h += (250 + fbm(x, z, 2500, 4, 10) * 45 - h) * plateau;

            h += t.shoulder * inland * (40 + 60 * rough);
            h -= t.rift * inland * 55;

            double arc = t.arc * smooth(fbm(x, z, cell * 0.04, 6, 13) * 4 + 0.5);
            h += arc * (30 + 200 * rough);
            mountain = Math.max(mountain, arc);
        } else {
            double shelf = smooth(-continent / 0.025);
            double deep = smooth((-continent - 0.03) / 0.06);
            h = 61 - shelf * 13 - deep * 45 + fbm(x, z, 900, 4, 6) * 10;
            h += t.ridge * deep * (18 + 30 * rough);
            h -= t.trench * deep * 45;
            // Volcanic island chains rise straight out of the sea
            double arc = t.arc * smooth(fbm(x, z, cell * 0.04, 6, 13) * 4 + 0.5);
            h += (75 + 190 * rough - h) * arc;
            mountain = arc * smooth((h - SEA) / 30);
            if (h > SEA) land = true;
        }

        // Volcanoes, one per 7 km square at most, only on subduction zones
        double volcanic = Math.max(t.andes, t.arc);
        if (land && volcanic > 0.35) h += volcano(x, z);

        if (land) {
            // Rivers cut channels in lowlands and U-shaped valleys in mountains
            double low = 1 - smooth((h - 80) / 55);
            floodplain = smooth((0.07 - river) / 0.055) * low;
            h += (66 - h) * floodplain * 0.85;
            if (river < 0.011 && low > 0.5) {
                h = 58 + river * 300;
                channel = true;
            }
            double cut = smooth((0.09 - river) / 0.08) * (1 - low) * mountain;
            h -= (h - 75) * cut * 0.5;
        }

        double lat = Math.abs(z) / (depth / 2.0);
        double deg = lat * 90;
        c.latitude = z < 0 ? deg : -deg;

        // Climate: zones by latitude, then rain shadows and distance from the sea
        double temperature = 28 - 48 * Math.pow(lat, 1.5) + fbm(x, z, 30000, 4, 7) * 9;
        double m = 0.46
                + 0.42 * Math.exp(-Math.pow(deg / 14, 2))
                - 0.30 * Math.exp(-Math.pow((deg - 26) / 10, 2))
                + 0.14 * Math.exp(-Math.pow((deg - 52) / 14, 2))
                - 0.18 * smooth((deg - 70) / 20)
                + fbm(x, z, 45000, 4, 8) * 0.45 + fbm(x, z, 5000, 3, 14) * 0.14
                + floodplain * 0.22 + t.foreland * 0.18 + (1 - inland) * 0.1;
        if (land) {
            // Trade winds blow from the east, westerlies from the west
            double west = smooth((deg - 25) / 10) - smooth((deg - 55) / 10);
            double shadow = 0, interior = 0;
            for (int side = 1; side >= -1; side -= 2) {
                double weight = side > 0 ? 1 - west : west;
                if (weight < 0.01) continue;
                Tectonics near = tectonics(wx + side * cell * 0.035, wz);
                Tectonics far = tectonics(wx + side * cell * 0.09, wz);
                shadow += weight * Math.max(near.range(), far.range() * 0.8);
                double upwind = fbm(wx + side * cell * 0.16, wz, width / 11.0, 5, 1) * 0.75 + far.bias - 0.035;
                interior += weight * smooth(upwind / 0.06);
            }
            m -= shadow * 0.34 * (1 - t.range()) + interior * 0.17 * smooth(deg / 20) + t.plateau * 0.22;
        }
        c.moisture = Math.max(0, Math.min(1, m));

        // Dunes in hot deserts, stepped mesas in dry canyon country
        if (land && !channel && c.moisture < 0.25 && temperature > 17 && mountain < 0.2) {
            h += (1 - Math.abs(fbm(x, z, 260, 2, 15)) * 2) * 9 * smooth((0.25 - c.moisture) / 0.1);
        }
        boolean mesa = land && !channel && c.moisture >= 0.22 && c.moisture < 0.33 && temperature > 14
                && fbm(x, z, 9000, 3, 16) > 0.08;
        if (mesa) {
            double lifted = h + Math.max(0, fbm(x, z, 1100, 4, 17)) * 110;
            double step = lifted / 14;
            h = (Math.floor(step) + smooth((step - Math.floor(step) - 0.75) * 4)) * 14;
        }

        c.height = (int) Math.max(MIN_Y + 6, Math.min(MIN_Y + HEIGHT - 20, Math.round(h)));
        c.temperature = temperature - Math.max(0, c.height - 70) * 0.065;
        c.mountain = Math.max(0, Math.min(1, mountain));

        c.biome = biome(c, land, channel, mesa, inland);
        c.region = region(c, t, land, channel, mesa, old, floodplain);

        double warmth = Math.exp(-Math.pow((c.temperature - 20) / 14.0, 2));
        c.fertility = Math.max(0.08, Math.min(1,
                (0.15 + c.moisture) * warmth * (1 - 0.7 * c.mountain) + floodplain * 0.3));
        geology(c, t, land, old, floodplain);
        return c;
    }

    /** Every pair of nearby plates adds its boundary features. Continuous everywhere. */
    private Tectonics tectonics(double x, double z) {
        x = ((x % width) + width) % width;
        z = ((z % depth) + depth) % depth;
        int gx = (int) (x * PX / width), gz = (int) (z * PZ / depth);
        double[] px = new double[9], pz = new double[9], dist = new double[9];
        int[] id = new int[9];
        double nearest = Double.MAX_VALUE;
        int n = 0;
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                int cx = gx + ox, cz = gz + oz;
                id[n] = Math.floorMod(cz, PZ) * PX + Math.floorMod(cx, PX);
                px[n] = plates[id[n]][0] + Math.floorDiv(cx, PX) * (double) width - x;
                pz[n] = plates[id[n]][1] + Math.floorDiv(cz, PZ) * (double) depth - z;
                dist[n] = Math.hypot(px[n], pz[n]);
                nearest = Math.min(nearest, dist[n]);
                n++;
            }
        }
        Tectonics t = new Tectonics();
        double sum = 0, total = 0;
        for (int i = 0; i < 9; i++) {
            double w = Math.exp(-(dist[i] - nearest) / (cell * 0.07));
            sum += w * (plates[id[i]][4] > 0 ? 0.13 : -0.11);
            total += w;
        }
        t.bias = sum / total;

        for (int i = 0; i < 9; i++) {
            if (dist[i] - nearest > cell * 0.5) continue;
            for (int j = i + 1; j < 9; j++) {
                if (dist[j] - nearest > cell * 0.5) continue;
                double[] a = plates[id[i]], b = plates[id[j]];
                double dx = px[j] - px[i], dz = pz[j] - pz[i];
                double apart = Math.hypot(dx, dz);
                double s = (dist[j] * dist[j] - dist[i] * dist[i]) / (2 * apart) / cell; // >0: on i's side
                if (Math.abs(s) > 0.3) continue;
                double gate = smooth(1 - (Math.max(dist[i], dist[j]) - nearest) / (cell * 0.5));
                double closing = ((a[2] - b[2]) * dx + (a[3] - b[3]) * dz) / apart;
                double k = Math.min(1, Math.abs(closing)) * gate;
                boolean ca = a[4] > 0, cb = b[4] > 0;
                // u is positive on the upper (overriding) plate
                boolean iUpper = ca != cb ? ca : id[i] > id[j];
                double u = iUpper ? s : -s;
                if (closing > 0) {
                    if (ca && cb) {
                        t.collision = Math.max(t.collision, k * bell(u, 0.03));
                        t.plateau = Math.max(t.plateau, k * smooth((u - 0.012) / 0.025) * smooth((0.17 - u) / 0.05));
                        t.foreland = Math.max(t.foreland, k * smooth((-u - 0.015) / 0.025) * smooth((0.13 + u) / 0.05));
                    } else if (ca || cb) {
                        t.andes = Math.max(t.andes, k * bell(u - 0.028, 0.022));
                        t.trench = Math.max(t.trench, k * bell(u + 0.016, 0.012));
                    } else {
                        t.arc = Math.max(t.arc, k * bell(u - 0.022, 0.012));
                        t.trench = Math.max(t.trench, k * bell(u + 0.012, 0.01));
                    }
                } else if (ca && cb) {
                    t.rift = Math.max(t.rift, k * bell(s, 0.009));
                    t.shoulder = Math.max(t.shoulder, k * bell(Math.abs(s) - 0.02, 0.008));
                } else if (!ca && !cb) {
                    t.ridge = Math.max(t.ridge, k * bell(s, 0.025));
                }
            }
        }
        return t;
    }

    private double volcano(int x, int z) {
        int cx = Math.max(1, width / 7000), cz = Math.max(1, depth / 7000);
        double gx = (x + width / 2.0) * cx / width, gz = (z + depth / 2.0) * cz / depth;
        int ix = (int) Math.floor(gx), iz = (int) Math.floor(gz);
        long h = mix(seed ^ mix(Math.floorMod(ix, cx) * 7919L + Math.floorMod(iz, cz) + 33));
        if (unit(h) > 0.35) return 0;
        double dx = (gx - ix - 0.3 - 0.4 * unit(mix(h + 1))) * width / cx;
        double dz = (gz - iz - 0.3 - 0.4 * unit(mix(h + 2))) * depth / cz;
        double r = Math.hypot(dx, dz) / 1100;
        if (r >= 1) return 0;
        double cone = 190 * Math.pow(1 - r, 1.7);
        if (r < 0.08) cone -= (0.08 - r) * 700; // crater
        return cone;
    }

    private String biome(Column c, boolean land, boolean channel, boolean mesa, double inland) {
        double t = c.temperature, m = c.moisture;
        if (!land) {
            boolean deep = c.height < 30;
            String d = deep ? "deep_" : "";
            if (t < -4) return d + "frozen_ocean";
            if (t < 9) return d + "cold_ocean";
            if (t < 21) return d + "ocean";
            return deep ? "deep_lukewarm_ocean" : "warm_ocean";
        }
        if (channel || c.height < SEA) return t < -3 ? "frozen_river" : "river";
        if (c.height > 170 && c.mountain > 0.2) {
            if (c.height > 330 && t < 2) return "jagged_peaks";
            if (t < -8) return "frozen_peaks";
            if (t < -1) return "snowy_slopes";
            if (m < 0.3) return "stony_peaks";
            if (t < 7) return "grove";
            return m > 0.6 ? "windswept_forest" : "meadow";
        }
        if (mesa) return m > 0.29 ? "wooded_badlands" : "badlands";
        if (c.height <= SEA + 2 && inland < 0.3) return t < -3 ? "snowy_beach" : "beach";
        if (t < -10) return m < 0.3 ? "ice_spikes" : "snowy_plains";
        if (t < -1) return m < 0.45 ? "snowy_plains" : "snowy_taiga";
        if (t < 7) return m < 0.3 ? "plains" : m < 0.7 ? "taiga" : "old_growth_spruce_taiga";
        if (t < 19) {
            if (m < 0.2) return "desert";
            if (m < 0.45) return "plains";
            if (m < 0.6) return "forest";
            if (m < 0.7) return "birch_forest";
            return c.height < 68 ? "swamp" : "dark_forest";
        }
        if (m < 0.27) return "desert";
        if (m < 0.52) return "savanna";
        if (m < 0.62) return "plains";
        if (m < 0.73) return "sparse_jungle";
        return c.height < 66 ? "mangrove_swamp" : "jungle";
    }

    /** Which real-world kind of landscape this is. */
    private String region(Column c, Tectonics t, boolean land, boolean channel, boolean mesa,
            double old, double floodplain) {
        if (!land) {
            if (t.trench > 0.4) return "Mariana-type ocean trench";
            if (t.ridge > 0.4) return "Mid-Atlantic-type ocean ridge";
            return c.height > 40 ? "continental shelf" : "open ocean";
        }
        if (channel) return "river";
        if (c.temperature < -13 && c.mountain < 0.3) {
            return c.latitude < 0 ? "Antarctic-type ice sheet" : "Greenland-type ice sheet";
        }
        if (t.arc > 0.3) return "Japan-type volcanic islands";
        if (c.mountain > 0.3) {
            if (t.collision >= t.andes && t.collision > 0.3) return "Himalaya-type range";
            if (t.andes > 0.3) return "Andes-type volcanic range";
        }
        if (t.plateau > 0.45) return "Tibet-type high plateau";
        if (old > 0.4) return "Appalachian-type old mountains";
        if (t.rift > 0.35 || t.shoulder > 0.4) return "East African-type rift valley";
        if (mesa) return "American Southwest-type canyon country";
        if (c.biome.equals("desert")) return c.temperature > 17 ? "Sahara-type desert" : "Gobi-type cold desert";
        if (t.foreland > 0.4 || floodplain > 0.6) return "Ganges-type river plain";
        if (c.biome.endsWith("jungle")) return "Amazon-type rainforest";
        if (c.biome.equals("savanna")) return "Serengeti-type savanna";
        if (c.biome.contains("taiga")) return "Siberian-type taiga";
        if (c.biome.startsWith("snowy") || c.biome.equals("ice_spikes")) return "Arctic-type tundra";
        if (c.biome.equals("plains")) return "Great Plains-type grassland";
        return "European-type temperate land";
    }

    /** One ore is rich (10x to 25x) in each province, following real-world geology. */
    private void geology(Column c, Tectonics t, boolean land, double old, double floodplain) {
        int x = c.x, z = c.z;
        double craton = fbm(x, z, 14000, 3, 20);
        double basin = fbm(x, z, 5000, 3, 22);
        double pick = fbm(x, z, 1800, 2, 23);
        Ore ore = null;
        if (Math.max(t.andes, t.arc) > 0.3) {
            ore = pick > 0 ? Ore.COPPER : Ore.REDSTONE;   // subduction volcanoes
        } else if (t.collision > 0.3 || old > 0.4) {
            ore = pick > 0.12 ? Ore.GOLD : pick < -0.12 ? Ore.EMERALD : Ore.LAPIS;
        } else if (land) {
            if (t.foreland > 0.3 || basin > 0.12) ore = Ore.COAL;    // sedimentary basins
            else if (craton > 0.2) ore = Ore.DIAMOND;                // kimberlite in old crust
            else if (craton > 0.04) ore = Ore.IRON;                  // banded iron formations
            else if (floodplain > 0.4 && pick > 0.05) ore = Ore.GOLD; // river placers
            else if (t.rift > 0.3) ore = Ore.COPPER;
        }
        c.richOre = ore;
        double richness = Math.max(0, Math.min(1, 0.5 + fbm(x, z, 1200, 2, 24) * 2));
        c.boost = 10 + 15 * richness;
    }

    private static double bell(double v, double w) {
        double q = v / w;
        return Math.exp(-q * q);
    }

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    private static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    public double fbm(double x, double z, double scale, int octaves, int salt) {
        double sum = 0, amp = 0.5, s = scale;
        for (int i = 0; i < octaves && s >= 16; i++) {
            sum += amp * octave(x, z, s, salt * 31 + i);
            amp *= 0.55;
            s /= 2;
        }
        return sum;
    }

    /** Sharp crests and branching gullies, 0..1. */
    private double ridged(double x, double z, double scale, int octaves, int salt) {
        double sum = 0, amp = 0.55, s = scale, previous = 1;
        for (int i = 0; i < octaves && s >= 16; i++) {
            double v = 1 - Math.min(1, Math.abs(octave(x, z, s, salt * 31 + i)) * 1.6);
            v *= v;
            sum += amp * v * previous;
            previous = v;
            amp *= 0.55;
            s /= 2.1;
        }
        return Math.min(1, sum);
    }

    private double octave(double x, double z, double s, int salt) {
        int cx = (int) Math.max(1, Math.round(width / s));
        int cz = (int) Math.max(1, Math.round(depth / s));
        return noise(x / width * cx, z / depth * cz, cx, cz, salt);
    }

    private double noise(double x, double z, int px, int pz, int salt) {
        int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z);
        double fx = x - x0, fz = z - z0;
        double a = grad(x0, z0, px, pz, salt, fx, fz);
        double b = grad(x0 + 1, z0, px, pz, salt, fx - 1, fz);
        double c = grad(x0, z0 + 1, px, pz, salt, fx, fz - 1);
        double d = grad(x0 + 1, z0 + 1, px, pz, salt, fx - 1, fz - 1);
        double u = fade(fx), v = fade(fz);
        double top = a + (b - a) * u;
        return (top + (c + (d - c) * u - top) * v) * 1.4;
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static final double[] COS = new double[1024], SIN = new double[1024];
    static {
        for (int i = 0; i < 1024; i++) {
            COS[i] = Math.cos(i * Math.PI / 512);
            SIN[i] = Math.sin(i * Math.PI / 512);
        }
    }

    private double grad(int ix, int iz, int px, int pz, int salt, double dx, double dz) {
        long h = mix(seed ^ salt * 0x9E3779B97F4A7C15L);
        h = mix(h ^ Math.floorMod(ix, px));
        h = mix(h ^ Math.floorMod(iz, pz));
        int angle = (int) (h >>> 54);
        return COS[angle] * dx + SIN[angle] * dz;
    }

    public static long mix(long v) {
        v = (v ^ (v >>> 30)) * 0xBF58476D1CE4E5B9L;
        v = (v ^ (v >>> 27)) * 0x94D049BB133111EBL;
        return v ^ (v >>> 31);
    }
}

package com.earthloop;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Saved with the world: the two map switches and what each player has explored. */
public class MapData extends SavedData {
    public boolean enabled = false;
    public boolean fog = true;
    private final Map<UUID, LongOpenHashSet> explored = new HashMap<>();

    public static MapData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(MapData::load, MapData::new, "earthloop_map");
    }

    public LongOpenHashSet explored(UUID player) {
        return explored.computeIfAbsent(player, id -> new LongOpenHashSet());
    }

    public void explore(UUID player, double x, double z, int width, int depth) {
        LongOpenHashSet set = explored(player);
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                if (dx * dx + dz * dz > 27) continue;
                int wx = Geography.wrap((int) Math.floor(x) + dx * MapRender.CELL, width);
                int wz = Geography.wrap((int) Math.floor(z) + dz * MapRender.CELL, depth);
                long key = ((long) Math.floorDiv(wx, MapRender.CELL) << 32)
                        | (Math.floorDiv(wz, MapRender.CELL) & 0xffffffffL);
                if (set.add(key)) setDirty();
            }
        }
    }

    private static MapData load(CompoundTag tag) {
        MapData data = new MapData();
        data.enabled = tag.getBoolean("enabled");
        data.fog = tag.getBoolean("fog");
        CompoundTag players = tag.getCompound("players");
        for (String key : players.getAllKeys()) {
            data.explored.put(UUID.fromString(key), new LongOpenHashSet(players.getLongArray(key)));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putBoolean("enabled", enabled);
        tag.putBoolean("fog", fog);
        CompoundTag players = new CompoundTag();
        explored.forEach((id, set) -> players.putLongArray(id.toString(), set.toLongArray()));
        tag.put("players", players);
        return tag;
    }
}

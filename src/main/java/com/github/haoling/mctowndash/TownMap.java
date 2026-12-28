package com.github.haoling.mctowndash;

import com.minecolonies.api.colony.IColony;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** 真上から見た地図。読み込み済みのチャンクだけを描き、読み込みは起こさない。 */
final class TownMap {
    private static final int MARGIN = 2;
    private static final int MAX_CHUNKS = 28;
    private static final int REFRESH_TICKS = 600;
    /** 1 回の問い合わせで描き直すチャンク数の上限。残りは次の問い合わせに回す。 */
    private static final int BUDGET = 80;

    static final byte UNKNOWN = 0;
    static final byte STALE = 1;
    static final byte LOADED = 2;

    private record Tile(byte[] colors, int tick) {}

    private static final Map<String, Map<Long, Tile>> CACHE = new HashMap<>();

    private TownMap() {}

    static void clear() {
        CACHE.clear();
    }

    static CompoundTag build(IColony colony) {
        CompoundTag tag = new CompoundTag();
        if (!(colony.getWorld() instanceof ServerLevel level)) {
            return tag;
        }
        ChunkPos center = new ChunkPos(colony.getCenter());
        int minX = center.x, maxX = center.x, minZ = center.z, maxZ = center.z;
        for (BlockPos pos : colony.getServerBuildingManager().getBuildings().keySet()) {
            ChunkPos c = new ChunkPos(pos);
            minX = Math.min(minX, c.x);
            maxX = Math.max(maxX, c.x);
            minZ = Math.min(minZ, c.z);
            maxZ = Math.max(maxZ, c.z);
        }
        minX = Math.max(minX - MARGIN, center.x - MAX_CHUNKS / 2);
        minZ = Math.max(minZ - MARGIN, center.z - MAX_CHUNKS / 2);
        int w = Math.min(maxX + MARGIN, center.x + MAX_CHUNKS / 2 - 1) - minX + 1;
        int h = Math.min(maxZ + MARGIN, center.z + MAX_CHUNKS / 2 - 1) - minZ + 1;

        Map<Long, Tile> tiles =
                CACHE.computeIfAbsent(level.dimension().location().toString(), k -> new HashMap<>());
        int now = level.getServer().getTickCount();
        int budget = BUDGET;
        byte[] colors = new byte[w * 16 * h * 16];
        byte[] states = new byte[w * h];
        boolean more = false;
        for (int cz = 0; cz < h; cz++) {
            for (int cx = 0; cx < w; cx++) {
                long key = ChunkPos.asLong(minX + cx, minZ + cz);
                LevelChunk chunk = level.getChunkSource().getChunkNow(minX + cx, minZ + cz);
                Tile tile = tiles.get(key);
                if (chunk != null && (tile == null || now - tile.tick() > REFRESH_TICKS)) {
                    if (budget > 0) {
                        budget--;
                        tile = new Tile(draw(level, chunk), now);
                        tiles.put(key, tile);
                    } else {
                        more = true;
                    }
                }
                states[cz * w + cx] = chunk != null ? LOADED : tile != null ? STALE : UNKNOWN;
                if (tile != null) {
                    for (int z = 0; z < 16; z++) {
                        System.arraycopy(tile.colors(), z * 16, colors, (cz * 16 + z) * w * 16 + cx * 16, 16);
                    }
                }
            }
        }
        tag.putBoolean("more", more);
        tag.putInt("x", minX * 16);
        tag.putInt("z", minZ * 16);
        tag.putInt("w", w);
        tag.putInt("h", h);
        tag.putByteArray("colors", colors);
        tag.putByteArray("states", states);
        return tag;
    }

    private static byte[] draw(ServerLevel level, LevelChunk chunk) {
        byte[] out = new byte[256];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int[] north = new int[16];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                MapColor color = MapColor.NONE;
                while (y >= level.getMinBuildHeight()) {
                    pos.set(chunk.getPos().getBlockX(x), y, chunk.getPos().getBlockZ(z));
                    BlockState state = chunk.getBlockState(pos);
                    color = state.getMapColor(level, pos);
                    if (color != MapColor.NONE) {
                        break;
                    }
                    y--;
                }
                MapColor.Brightness shade =
                        z == 0 || y == north[x]
                                ? MapColor.Brightness.NORMAL
                                : y > north[x] ? MapColor.Brightness.HIGH : MapColor.Brightness.LOW;
                north[x] = y;
                out[z * 16 + x] = color.getPackedId(shade);
            }
        }
        return out;
    }
}

package io.github.zelenusha.buildersmod.site;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

final class SiteFoundation {
    static final int Y = ConstructionSite.START_FLOOR_Y - 1;

    private SiteFoundation() { }

    static void fill(LevelAccessor level, ChunkPos chunk) {
        BlockPos start = new BlockPos(chunk.getMinBlockX(), Y, chunk.getMinBlockZ());
        for (BlockPos pos : BlockPos.betweenClosed(start, start.offset(15, 0, 15))) {
            if (level.isEmptyBlock(pos)) {
                level.setBlock(pos, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    static void retrofit(ServerLevel level, ChunkPos chunk, SiteLinks links) {
        AABB layer = new AABB(chunk.getMinBlockX(), Y, chunk.getMinBlockZ(), chunk.getMaxBlockX() + 1, Y + 1, chunk.getMaxBlockZ() + 1);
        if (level.players().stream().noneMatch(player -> player.getBoundingBox().intersects(layer))
                && links.markFoundationChecked(chunk.toLong())) {
            fill(level, chunk);
        }
    }
}

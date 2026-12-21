package de.glowcube.groqbot.bot;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** Sucht Blöcke in den geladenen Chunks um den Spieler. Ueberspringt Sektionen, die den Block nicht enthalten können. */
public final class BlockScan {
	private BlockScan() {}

	private record Hit(BlockPos pos, double score) {}

	public static List<BlockPos> find(Level level, BlockPos center, int chunkRadius, Predicate<BlockState> pred,
			LongSet skip, int limit) {
		List<Hit> hits = new ArrayList<>();
		forEach(level, center, chunkRadius, pred, (pos, state) -> {
			if (skip.contains(pos.asLong())) return;
			double dx = pos.getX() - center.getX();
			double dy = pos.getY() - center.getY();
			double dz = pos.getZ() - center.getZ();
			hits.add(new Hit(pos, dx * dx + dz * dz + dy * dy * 1.5));
		});
		hits.sort(Comparator.comparingDouble(Hit::score));
		List<BlockPos> out = new ArrayList<>(Math.min(limit, hits.size()));
		for (int i = 0; i < hits.size() && i < limit; i++) out.add(hits.get(i).pos());
		return out;
	}

	public static void forEach(Level level, BlockPos center, int chunkRadius, Predicate<BlockState> pred,
			BiConsumer<BlockPos, BlockState> action) {
		int cx = center.getX() >> 4, cz = center.getZ() >> 4;
		for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
			for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
				int chx = cx + dx, chz = cz + dz;
				if (!level.getChunkSource().hasChunk(chx, chz)) continue;
				LevelChunk chunk = level.getChunk(chx, chz);
				LevelChunkSection[] sections = chunk.getSections();
				for (int i = 0; i < sections.length; i++) {
					LevelChunkSection sec = sections[i];
					if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(pred)) continue;
					int baseY = level.getSectionYFromSectionIndex(i) << 4;
					for (int y = 0; y < 16; y++) {
						for (int z = 0; z < 16; z++) {
							for (int x = 0; x < 16; x++) {
								BlockState s = sec.getBlockState(x, y, z);
								if (pred.test(s)) {
									action.accept(new BlockPos((chx << 4) + x, baseY + y, (chz << 4) + z), s);
								}
							}
						}
					}
				}
			}
		}
	}
}

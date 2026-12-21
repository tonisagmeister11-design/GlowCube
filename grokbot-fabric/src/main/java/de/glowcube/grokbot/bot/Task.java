package de.glowcube.grokbot.bot;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Predicate;

/** Ein Auftrag für den Bot. */
public sealed interface Task permits Task.Mine, Task.GoTo {
	String label();

	/** Blöcke abbauen, bis count Stueck (bzw. count Items) beisammen sind. */
	final class Mine implements Task {
		public final String label;
		public final Predicate<BlockState> blocks;
		public final Item item; // darf null sein: dann zählen abgebaute Blöcke
		public final int count;
		public final Integer targetY; // Höhe zum Suchen, wenn nichts in Sicht ist
		int startCount;
		int mined;

		public Mine(String label, Predicate<BlockState> blocks, Item item, int count, Integer targetY) {
			this.label = label;
			this.blocks = blocks;
			this.item = item;
			this.count = count;
			this.targetY = targetY;
		}

		@Override
		public String label() {
			return label;
		}
	}

	record GoTo(String label, BlockPos pos) implements Task {}
}

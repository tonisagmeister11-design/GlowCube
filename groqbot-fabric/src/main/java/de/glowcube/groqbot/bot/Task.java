package de.glowcube.groqbot.bot;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Predicate;

/** Ein Auftrag für den Bot. */
public sealed interface Task permits Task.Mine, Task.GoTo, Task.Craft, Task.Hunt, Task.Seed {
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
		boolean started;
		int toolCrafts;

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

	/**
	 * Ein Item craften. Fehlende Zutaten craftet oder farmt der Bot vorher selbst.
	 * absolute = true: so lange, bis count Stueck im Inventar sind (fuer Zwischenschritte);
	 * sonst count Stueck zusaetzlich.
	 */
	final class Craft implements Task {
		public final String label;
		public final Item item;
		public final int count;
		public final boolean absolute;
		final int depth;
		int target = -1;
		int subTasks;

		public Craft(String label, Item item, int count, boolean absolute, int depth) {
			this.label = label;
			this.item = item;
			this.count = count;
			this.absolute = absolute;
			this.depth = depth;
		}

		public static Craft of(Item item, int count) {
			return new Craft(count + "x " + new net.minecraft.world.item.ItemStack(item).getHoverName().getString() + " craften",
					item, count, false, 0);
		}

		@Override
		public String label() {
			return label;
		}
	}

	/** Tiere jagen, bis count Essens-Items im Inventar sind. auto = vom Bot selbst gestartet (Hunger). */
	final class Hunt implements Task {
		public final int count;
		final boolean auto;
		int kills;
		int ticks;

		public Hunt(int count, boolean auto) {
			this.count = count;
			this.auto = auto;
		}

		@Override
		public String label() {
			return "Essen besorgen";
		}
	}

	/** Herumlaufen, bis SeedCrackerX den Seed der Welt kennt (Strukturen, Dungeons, Biome sammeln). */
	final class Seed implements Task {
		public final int maxMinutes;
		int ticks;
		int legs;

		public Seed(int maxMinutes) {
			this.maxMinutes = maxMinutes;
		}

		@Override
		public String label() {
			return "Seed herausfinden";
		}
	}
}

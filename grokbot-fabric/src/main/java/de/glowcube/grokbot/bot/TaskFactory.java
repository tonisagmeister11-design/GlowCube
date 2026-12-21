package de.glowcube.grokbot.bot;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/** Baut Aufträge aus Block-/Item-Namen (von Grok oder den Schnellknöpfen). */
public final class TaskFactory {
	private TaskFactory() {}

	public static final class BadSpec extends RuntimeException {
		public BadSpec(String msg) {
			super(msg);
		}
	}

	// Vanilla-Tags, für die es in 26.4 keine Konstanten in BlockTags gibt
	public static final TagKey<Block> COAL_ORES = tag("coal_ores");
	public static final TagKey<Block> REDSTONE_ORES = tag("redstone_ores");
	public static final TagKey<Block> LAPIS_ORES = tag("lapis_ores");
	public static final TagKey<Block> DIAMOND_ORES = tag("diamond_ores");
	public static final TagKey<Block> EMERALD_ORES = tag("emerald_ores");

	private static TagKey<Block> tag(String path) {
		return TagKey.create(Registries.BLOCK, Identifier.withDefaultNamespace(path));
	}

	/** Schnellauftraege für die Knöpfe im Menü - brauchen keine KI. */
	public static Task.Mine wood(int count) {
		return new Task.Mine(count + " Holz", s -> s.is(BlockTags.LOGS), null, count, null);
	}

	public static Task.Mine stone(int count) {
		Set<Block> set = Set.of(Blocks.STONE, Blocks.DEEPSLATE);
		return new Task.Mine(count + " Stein", s -> set.contains(s.getBlock()), null, count, null);
	}

	public static Task.Mine coal(int count) {
		return new Task.Mine(count + " Kohle", s -> s.is(COAL_ORES), Items.COAL, count, 45);
	}

	public static Task.Mine iron(int count) {
		return new Task.Mine(count + " Eisenerz", s -> s.is(BlockTags.IRON_ORES), Items.RAW_IRON, count, 16);
	}

	public static Task.Mine diamonds(int count) {
		return new Task.Mine(count + " Diamanten", s -> s.is(DIAMOND_ORES), Items.DIAMOND, count, -58);
	}

	/** Craft-Auftrag aus einer Item-ID wie "minecraft:stone_pickaxe" oder "torch". */
	public static Task.Craft craft(String itemSpec, int count) {
		if (itemSpec == null || itemSpec.isBlank()) throw new BadSpec("Kein Item zum Craften angegeben.");
		Identifier id = Identifier.tryParse(withNs(itemSpec.trim().toLowerCase(Locale.ROOT)));
		Optional<Item> it = id == null ? Optional.empty() : BuiltInRegistries.ITEM.getOptional(id);
		if (it.isEmpty() || it.get() == Items.AIR) throw new BadSpec("Unbekanntes Item: " + itemSpec);
		return Task.Craft.of(it.get(), Math.max(1, Math.min(640, count)));
	}

	/** Die beste Spitzhacke, die sich mit dem Inventar craften laesst (sonst Holz). */
	public static Task bestPickaxe() {
		var p = net.minecraft.client.Minecraft.getInstance().player;
		Item pick = Items.WOODEN_PICKAXE;
		if (p != null) {
			Item best = Recipes.pickaxeFor(p, Blocks.STONE.defaultBlockState(), new String[1]);
			if (best != null) pick = best;
		}
		return Task.Craft.of(pick, 1);
	}

	/**
	 * Abbau-Auftrag aus Namen wie "minecraft:oak_log", "oak_log" oder "#minecraft:logs".
	 * Zu jedem Erz kommt automatisch die Tiefenschiefer-Variante dazu.
	 */
	public static Task.Mine mine(String label, List<String> blockSpecs, String itemSpec, int count, Integer y) {
		Set<Block> blocks = new HashSet<>();
		List<TagKey<Block>> tags = new ArrayList<>();
		List<String> unknown = new ArrayList<>();
		for (String raw : blockSpecs) {
			if (raw == null || raw.isBlank()) continue;
			String spec = raw.trim().toLowerCase(Locale.ROOT);
			if (spec.startsWith("#")) {
				Identifier id = Identifier.tryParse(spec.substring(1));
				if (id == null) {
					unknown.add(raw);
					continue;
				}
				tags.add(TagKey.create(Registries.BLOCK, id));
				continue;
			}
			Optional<Block> b = block(spec);
			if (b.isEmpty()) {
				unknown.add(raw);
				continue;
			}
			blocks.add(b.get());
			// Erz ohne Tiefenschiefer-Variante? Dazunehmen.
			Identifier id = BuiltInRegistries.BLOCK.getKey(b.get());
			if (id.getPath().endsWith("_ore") && !id.getPath().startsWith("deepslate_")) {
				block(id.getNamespace() + ":deepslate_" + id.getPath()).ifPresent(blocks::add);
			}
		}
		if (blocks.isEmpty() && tags.isEmpty()) {
			throw new BadSpec("Unbekannte Blöcke: " + String.join(", ", unknown));
		}
		Predicate<BlockState> pred = s -> {
			if (blocks.contains(s.getBlock())) return true;
			for (TagKey<Block> t : tags) if (s.is(t)) return true;
			return false;
		};
		Item item = null;
		if (itemSpec != null && !itemSpec.isBlank()) {
			Identifier id = Identifier.tryParse(withNs(itemSpec.trim().toLowerCase(Locale.ROOT)));
			if (id != null) {
				Optional<Item> it = BuiltInRegistries.ITEM.getOptional(id);
				if (it.isPresent() && it.get() != Items.AIR) item = it.get();
			}
		}
		if (y == null) y = defaultY(blocks);
		int c = Math.max(1, Math.min(2304, count));
		String l = label == null || label.isBlank() ? describe(blocks, tags) : label;
		return new Task.Mine(l, pred, item, c, y);
	}

	private static Optional<Block> block(String spec) {
		Identifier id = Identifier.tryParse(withNs(spec));
		if (id == null) return Optional.empty();
		return BuiltInRegistries.BLOCK.getOptional(id).filter(b -> b != Blocks.AIR);
	}

	private static String withNs(String s) {
		return s.contains(":") ? s : "minecraft:" + s;
	}

	/** Typische Höhe, auf der man ein Erz am ehesten findet. */
	private static Integer defaultY(Set<Block> blocks) {
		Integer best = null;
		for (Block b : blocks) {
			String p = BuiltInRegistries.BLOCK.getKey(b).getPath();
			Integer y = null;
			if (p.contains("diamond_ore") || p.contains("redstone_ore")) y = -58;
			else if (p.contains("lapis_ore")) y = 0;
			else if (p.contains("gold_ore") && !p.contains("nether")) y = -16;
			else if (p.contains("iron_ore")) y = 16;
			else if (p.contains("copper_ore")) y = 48;
			else if (p.contains("coal_ore")) y = 45;
			else if (p.contains("emerald_ore")) y = 100;
			else if (p.equals("ancient_debris")) y = 15;
			if (y != null && (best == null || y < best)) best = y;
		}
		return best;
	}

	private static String describe(Set<Block> blocks, List<TagKey<Block>> tags) {
		if (!blocks.isEmpty()) return blocks.iterator().next().getName().getString();
		return tags.getFirst().location().getPath();
	}
}

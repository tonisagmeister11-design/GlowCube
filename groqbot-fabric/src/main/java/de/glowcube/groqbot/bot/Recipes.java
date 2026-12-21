package de.glowcube.groqbot.bot;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Rezeptwissen fuer den Bot.
 *
 * Ausgefuehrt wird immer ueber das Rezeptbuch des Spielers (so craftet auch der
 * Server). Ist ein Rezept dort noch nicht freigeschaltet, kennt der Bot fuer die
 * Grundsachen (Bretter, Stoecke, Werkbank, Werkzeuge, Ofen, Truhe, Fackeln) die
 * Zutaten trotzdem - damit kann er planen, was er erst sammeln muss. Sobald er
 * die Zutaten hat, schaltet Minecraft das Rezept frei.
 */
public final class Recipes {
	private Recipes() {}

	/** Eine Zutat: welche Items passen, wie viele pro Craft-Vorgang. */
	public record Req(Predicate<ItemStack> test, List<Item> options, int count) {}

	/** Ein Plan: Rezeptbuch-Eintrag (oder null, wenn nur aus eigenem Wissen), Zutaten, Ergebnis pro Vorgang, Werkbank noetig? */
	public record Plan(RecipeDisplayEntry entry, List<Req> reqs, int outCount, boolean needsTable) {}

	// ------------------------------------------------------------------ Rezeptbuch

	public static ContextMap ctx(LocalPlayer p) {
		return SlotDisplayContext.fromLevel(p.level());
	}

	/** Alle bekannten Crafting-Rezepte, die dieses Item herstellen. */
	public static List<RecipeDisplayEntry> entriesFor(LocalPlayer p, Item item) {
		ContextMap ctx = ctx(p);
		List<RecipeDisplayEntry> out = new ArrayList<>();
		for (var col : p.getRecipeBook().getCollections()) {
			for (RecipeDisplayEntry e : col.getRecipes()) {
				RecipeDisplay d = e.display();
				if (!(d instanceof ShapedCraftingRecipeDisplay) && !(d instanceof ShapelessCraftingRecipeDisplay)) continue;
				if (e.craftingRequirements().isEmpty()) continue;
				List<ItemStack> res = e.resultItems(ctx);
				if (!res.isEmpty() && res.getFirst().is(item)) out.add(e);
			}
		}
		return out;
	}

	public static boolean fits2x2(RecipeDisplay d) {
		if (d instanceof ShapedCraftingRecipeDisplay s) return s.width() <= 2 && s.height() <= 2;
		if (d instanceof ShapelessCraftingRecipeDisplay s) return s.ingredients().size() <= 4;
		return false;
	}

	public static StackedItemContents contents(LocalPlayer p) {
		StackedItemContents c = new StackedItemContents();
		Inventory inv = p.getInventory();
		for (int i = 0; i < 36; i++) c.accountStack(inv.getItem(i));
		return c;
	}

	public static int count(LocalPlayer p, Predicate<ItemStack> test) {
		Inventory inv = p.getInventory();
		int n = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty() && test.test(st)) n += st.getCount();
		}
		return n;
	}

	/** Bester Plan fuer ein Item: erst das Rezeptbuch, sonst eigenes Wissen. null = unbekannt. */
	public static Plan plan(LocalPlayer p, Item item) {
		List<RecipeDisplayEntry> entries = entriesFor(p, item);
		if (!entries.isEmpty()) {
			StackedItemContents c = contents(p);
			RecipeDisplayEntry best = null;
			int bestMissing = Integer.MAX_VALUE;
			for (RecipeDisplayEntry e : entries) {
				if (e.canCraft(c)) {
					best = e;
					break;
				}
				int missing = 0;
				for (Req r : reqsOf(e)) missing += Math.max(0, r.count() - count(p, r.test()));
				if (missing < bestMissing) {
					bestMissing = missing;
					best = e;
				}
			}
			List<ItemStack> res = best.resultItems(ctx(p));
			return new Plan(best, reqsOf(best), Math.max(1, res.getFirst().getCount()), !fits2x2(best.display()));
		}
		return hint(item);
	}

	private static List<Req> reqsOf(RecipeDisplayEntry e) {
		Map<Ingredient, Integer> grouped = new LinkedHashMap<>();
		for (Ingredient ing : e.craftingRequirements().orElse(List.of())) grouped.merge(ing, 1, Integer::sum);
		List<Req> out = new ArrayList<>();
		grouped.forEach((ing, n) -> out.add(new Req(ing::test, ing.items().map(Holder::value).toList(), n)));
		return out;
	}

	// ------------------------------------------------------------------ eigenes Wissen

	private static Req item(Item it, int n) {
		return new Req(s -> s.is(it), List.of(it), n);
	}

	private static Req tag(TagKey<Item> tag, int n) {
		List<Item> opts = new ArrayList<>();
		for (Holder<Item> h : BuiltInRegistries.ITEM.getTagOrEmpty(tag)) opts.add(h.value());
		return new Req(s -> s.is(tag), opts, n);
	}

	/** Zutaten fuer die wichtigsten Grundrezepte, auch wenn sie noch nicht freigeschaltet sind. */
	public static Plan hint(Item item) {
		Identifier id = BuiltInRegistries.ITEM.getKey(item);
		String path = id.getPath();
		if (path.endsWith("_planks")) {
			String wood = path.substring(0, path.length() - "_planks".length());
			for (String suffix : new String[]{"_logs", "_stems"}) {
				TagKey<Item> logs = TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(id.getNamespace(), wood + suffix));
				if (BuiltInRegistries.ITEM.getTagOrEmpty(logs).iterator().hasNext()) {
					return new Plan(null, List.of(tag(logs, 1)), 4, false);
				}
			}
			return null;
		}
		if (item == Items.STICK) return new Plan(null, List.of(tag(ItemTags.PLANKS, 2)), 4, false);
		if (item == Items.CRAFTING_TABLE) return new Plan(null, List.of(tag(ItemTags.PLANKS, 4)), 1, false);
		if (item == Items.CHEST) return new Plan(null, List.of(tag(ItemTags.PLANKS, 8)), 1, true);
		if (item == Items.FURNACE) return new Plan(null, List.of(tag(ItemTags.STONE_CRAFTING_MATERIALS, 8)), 1, true);
		if (item == Items.TORCH) return new Plan(null, List.of(tag(ItemTags.COALS, 1), item(Items.STICK, 1)), 4, false);

		// Werkzeuge: <material>_<art>
		int us = path.lastIndexOf('_');
		if (us < 0) return null;
		String mat = path.substring(0, us);
		String kind = path.substring(us + 1);
		Req material = switch (mat) {
			case "wooden" -> tag(ItemTags.PLANKS, 1);
			case "stone" -> tag(ItemTags.STONE_TOOL_MATERIALS, 1);
			case "iron" -> item(Items.IRON_INGOT, 1);
			case "golden" -> item(Items.GOLD_INGOT, 1);
			case "diamond" -> item(Items.DIAMOND, 1);
			default -> null;
		};
		if (material == null) return null;
		int[] mn = switch (kind) {
			case "pickaxe", "axe" -> new int[]{3, 2};
			case "shovel" -> new int[]{1, 2};
			case "sword" -> new int[]{2, 1};
			case "hoe" -> new int[]{2, 2};
			default -> null;
		};
		if (mn == null) return null;
		return new Plan(null, List.of(new Req(material.test(), material.options(), mn[0]), item(Items.STICK, mn[1])), 1, true);
	}

	// ------------------------------------------------------------------ Rohstoffe

	/** Auftrag, um ein Grundmaterial zu farmen - oder null, wenn der Bot das nicht kann (z.B. Schmelzen). */
	public static Task rawGatherTask(Item item, int amount) {
		ItemStack st = new ItemStack(item);
		if (st.is(ItemTags.LOGS)) return TaskFactory.wood(Math.max(amount, 3));
		if (st.is(ItemTags.STONE_TOOL_MATERIALS) || st.is(ItemTags.STONE_CRAFTING_MATERIALS)) {
			return TaskFactory.stone(Math.max(amount, 3));
		}
		if (item == Items.COAL) return TaskFactory.coal(Math.max(amount, 1));
		if (item == Items.DIAMOND) return TaskFactory.diamonds(Math.max(amount, 1));
		if (item == Items.RAW_IRON) return TaskFactory.iron(Math.max(amount, 1));
		return null;
	}

	// ------------------------------------------------------------------ Spitzhacken

	private static final Item[] PICKAXES = {Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE};

	/**
	 * Welche Spitzhacke soll der Bot craften, um diesen Block abzubauen? Nimmt die beste,
	 * fuer die das Material schon da ist, sonst die einfachste, die reicht.
	 * Liefert null mit Grund in reason[0], wenn das nicht geht.
	 */
	public static Item pickaxeFor(LocalPlayer p, BlockState state, String[] reason) {
		int required = -1;
		for (int i = 0; i < PICKAXES.length; i++) {
			if (!state.requiresCorrectToolForDrops() || new ItemStack(PICKAXES[i]).isCorrectToolForDrops(state)) {
				required = i;
				break;
			}
		}
		if (required < 0) {
			reason[0] = "Dafür reicht keine Spitzhacke, die ich craften kann.";
			return null;
		}
		if (required <= 3 && count(p, s -> s.is(Items.DIAMOND)) >= 3) return Items.DIAMOND_PICKAXE;
		if (required <= 2 && count(p, s -> s.is(Items.IRON_INGOT)) >= 3) return Items.IRON_PICKAXE;
		if (required <= 1 && count(p, s -> s.is(ItemTags.STONE_TOOL_MATERIALS)) >= 3) return Items.STONE_PICKAXE;
		if (required == 0) return Items.WOODEN_PICKAXE;
		if (required == 1) return Items.STONE_PICKAXE; // Bruchstein farmt er dann selbst
		reason[0] = required == 2
				? "Dafür brauche ich eine Eisenspitzhacke, habe aber keine 3 Eisenbarren (Schmelzen kann ich noch nicht)."
				: "Dafür brauche ich eine Diamantspitzhacke, habe aber keine 3 Diamanten.";
		return null;
	}

	public static boolean hasAnyPickaxe(LocalPlayer p) {
		return count(p, s -> s.is(ItemTags.PICKAXES) && !WorldUtil.almostBroken(s)) > 0;
	}
}

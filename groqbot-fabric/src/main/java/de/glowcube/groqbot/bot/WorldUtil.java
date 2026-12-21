package de.glowcube.groqbot.bot;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Fragen an die Welt, die Wegfindung und Steuerung brauchen. */
public final class WorldUtil {
	private WorldUtil() {}

	/** Blöcke, die man weder betreten noch beruehren will. */
	public static boolean isDangerous(BlockState s) {
		Block b = s.getBlock();
		return b == Blocks.LAVA || b == Blocks.MAGMA_BLOCK || b == Blocks.CACTUS
				|| b == Blocks.SWEET_BERRY_BUSH || b == Blocks.POWDER_SNOW || b == Blocks.CAMPFIRE
				|| b == Blocks.SOUL_CAMPFIRE || b == Blocks.WITHER_ROSE || b == Blocks.COBWEB
				|| b == Blocks.POINTED_DRIPSTONE || b instanceof BaseFireBlock;
	}

	/** Darf der Bot hier mit Füßen oder Kopf durchgehen, ohne etwas abzubauen? */
	public static boolean passable(Level l, BlockPos p) {
		BlockState s = l.getBlockState(p);
		if (!s.getFluidState().isEmpty()) return false;
		if (isDangerous(s)) return false;
		return s.getCollisionShape(l, p).isEmpty();
	}

	/** Kann man auf diesem Block stehen (volle Oberseite, nicht gefaehrlich)? */
	public static boolean canStandOn(Level l, BlockPos below) {
		BlockState s = l.getBlockState(below);
		if (isDangerous(s) || !s.getFluidState().isEmpty()) return false;
		VoxelShape sh = s.getCollisionShape(l, below);
		if (sh.isEmpty()) return false;
		double top = sh.max(Direction.Axis.Y);
		return top >= 0.8 && top <= 1.0;
	}

	/** Darf der Bot diesen Block abbauen, ohne Schaden anzurichten? */
	public static boolean canBreak(Level l, BlockPos p) {
		BlockState s = l.getBlockState(p);
		if (s.isAir()) return true;
		if (!s.getFluidState().isEmpty()) return false;
		if (s.hasBlockEntity()) return false; // Truhen, Oefen, Betten, Schilder ...
		Block b = s.getBlock();
		if (b instanceof DoorBlock || b instanceof FenceGateBlock || b instanceof TrapDoorBlock
				|| b instanceof CraftingTableBlock) return false;
		if (s.getDestroySpeed(l, p) < 0) return false; // Grundgestein
		if (isDangerous(s) && b != Blocks.COBWEB && b != Blocks.POINTED_DRIPSTONE) return false;
		// Keine Fluessigkeit daneben, sonst laeuft sie in den Gang (Lava!)
		for (Direction d : Direction.values()) {
			if (d == Direction.DOWN) continue;
			if (!l.getFluidState(p.relative(d)).isEmpty()) return false;
		}
		return true;
	}

	/** Grob geschaetzte Ticks zum Abbauen mit dem besten Werkzeug der Hotbar. */
	public static double breakTicks(LocalPlayer pl, Level l, BlockPos p) {
		BlockState s = l.getBlockState(p);
		if (s.isAir()) return 0;
		if (pl.isCreative()) return 1;
		float hardness = s.getDestroySpeed(l, p);
		if (hardness <= 0) return 1;
		Inventory inv = pl.getInventory();
		double best = progress(ItemStack.EMPTY, s, hardness);
		for (int i = 0; i < 9; i++) {
			best = Math.max(best, progress(inv.getItem(i), s, hardness));
		}
		return Math.ceil(1.0 / best);
	}

	private static double progress(ItemStack st, BlockState s, float hardness) {
		float speed = st.isEmpty() ? 1f : Math.max(1f, st.getDestroySpeed(s));
		boolean ok = !s.requiresCorrectToolForDrops() || (!st.isEmpty() && st.isCorrectToolForDrops(s));
		return speed / hardness / (ok ? 30.0 : 100.0);
	}

	/** Bestes Hotbar-Werkzeug für diesen Block, -1 wenn die Hand am besten ist. */
	public static int bestHotbarSlot(LocalPlayer pl, BlockState s) {
		Inventory inv = pl.getInventory();
		int best = -1;
		double bestScore = score(ItemStack.EMPTY, s);
		for (int i = 0; i < 9; i++) {
			ItemStack st = inv.getItem(i);
			if (st.isEmpty() || almostBroken(st)) continue;
			double sc = score(st, s);
			if (sc > bestScore) {
				bestScore = sc;
				best = i;
			}
		}
		return best;
	}

	private static double score(ItemStack st, BlockState s) {
		float speed = st.isEmpty() ? 1f : st.getDestroySpeed(s);
		boolean ok = !s.requiresCorrectToolForDrops() || (!st.isEmpty() && st.isCorrectToolForDrops(s));
		return (ok ? 1000 : 0) + speed;
	}

	public static boolean almostBroken(ItemStack st) {
		return st.isDamageableItem() && st.getMaxDamage() - st.getDamageValue() <= 2;
	}

	/** Hat der Spieler irgendwo ein Werkzeug, das diesen Block mit Drop abbaut? Liefert den Inventar-Index oder -1. */
	public static int findCorrectTool(LocalPlayer pl, BlockState s) {
		if (!s.requiresCorrectToolForDrops()) return -2; // jedes Werkzeug geht
		Inventory inv = pl.getInventory();
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty() && !almostBroken(st) && st.isCorrectToolForDrops(s)) return i;
		}
		return -1;
	}

	/** Freie Hotbar-Stelle, sonst eine ohne Werkzeug, sonst 8. */
	public static int spareHotbarSlot(LocalPlayer pl) {
		Inventory inv = pl.getInventory();
		for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) return i;
		for (int i = 8; i >= 0; i--) {
			if (!inv.getItem(i).isDamageableItem()) return i;
		}
		return 8;
	}

	/**
	 * Beste Waffe im Inventar: zuerst Schwerter, sonst irgendein Werkzeug (Axt, Spitzhacke, Schaufel, Hacke),
	 * jeweils das mit dem meisten Schaden. -1 = nichts dabei, dann mit der Faust.
	 */
	public static int bestWeaponSlot(LocalPlayer pl) {
		Inventory inv = pl.getInventory();
		int best = -1;
		double bestScore = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (st.isEmpty()) continue;
			double score;
			if (st.is(ItemTags.SWORDS)) score = 1000;
			else if (st.is(ItemTags.AXES) || st.is(ItemTags.PICKAXES) || st.is(ItemTags.SHOVELS) || st.is(ItemTags.HOES)) score = 500;
			else continue;
			score += attackDamage(st);
			if (almostBroken(st)) score -= 200; // fast kaputte Werkzeuge nur im Notfall
			if (i < 9) score += 0.1; // bei Gleichstand nicht umräumen
			if (score > bestScore) {
				bestScore = score;
				best = i;
			}
		}
		return best;
	}

	public static double attackDamage(ItemStack st) {
		return st.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
				.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND);
	}
}

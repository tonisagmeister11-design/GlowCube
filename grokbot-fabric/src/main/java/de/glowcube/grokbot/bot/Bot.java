package de.glowcube.grokbot.bot;

import de.glowcube.grokbot.BotConfig;
import de.glowcube.grokbot.ChatLog;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Random;

/**
 * Fuehrt die Aufträge aus: Ziel suchen, hinlaufen (und dabei graben),
 * abbauen, Drops einsammeln. Laeuft komplett auf dem Client, jeden Tick.
 */
public final class Bot {
	public static final Bot INSTANCE = new Bot();

	private static final double REACH = 4.2;
	private static final double EYE = 1.62;

	private enum Phase { FIND, SEARCH, FOLLOW, MINE, PICKUP }

	private enum Purpose { TARGET, EXPLORE, ITEM, GOTO }

	private final Deque<Task> queue = new ArrayDeque<>();
	private final Random random = new Random();
	private Task current;
	private Phase phase = Phase.FIND;

	// Suche und Weg
	private PathFinder search;
	private PathFinder.Goal goal;
	private Purpose purpose;
	private boolean partialOk;
	private double searchStartH;
	private List<BlockPos> path;
	private int pathIndex;
	private BlockPos pathStart;
	private int nodeTicks;
	private int repaths;

	// Abbauen
	private BlockPos target;
	private BlockPos miningPos;
	private int mineTicks;
	private final LongOpenHashSet blacklist = new LongOpenHashSet();
	private boolean missingTool;
	private BlockState missingToolFor;

	// Erkunden
	private Direction exploreDir = Direction.NORTH;
	private int exploreCount;
	private int gotoFails;

	// Drops
	private int pickupTicks;
	private BlockPos lastMined;
	private final IntOpenHashSet ignoredItems = new IntOpenHashSet();
	private final Int2IntOpenHashMap itemTries = new Int2IntOpenHashMap();
	private boolean finalSweep;

	// Essen
	private int eatTicks;
	private int eatStartFood;

	// Eingaben für diesen Tick
	private boolean forward, jump, use;
	private float wantYaw, wantPitch;
	private boolean wantLook;
	private boolean keysHeld;
	private String status = "Bereit";
	private int ticks;

	private static final boolean DEBUG = Boolean.getBoolean("grokbot.debug");

	private static void debug(String fmt, Object... args) {
		if (DEBUG) de.glowcube.grokbot.GrokBotClient.LOG.info("[bot] " + fmt, args);
	}

	private Bot() {}

	// ------------------------------------------------------------------ Steuerung von aussen

	public boolean isActive() {
		return current != null || !queue.isEmpty();
	}

	public String statusLine() {
		if (!isActive()) return "Bereit - sag mir, was ich farmen soll.";
		int more = queue.size();
		return status + (more > 0 ? "  (+" + more + " weitere)" : "");
	}

	public List<String> queuedLabels() {
		List<String> out = new java.util.ArrayList<>();
		if (current != null) out.add(current.label());
		for (Task t : queue) out.add(t.label());
		return out;
	}

	public void enqueue(List<Task> tasks, boolean replace) {
		if (replace) stop(null);
		queue.addAll(tasks);
	}

	public void stop(String reason) {
		boolean was = isActive();
		queue.clear();
		endTask();
		releaseKeys();
		if (was && reason != null) ChatLog.bot(reason);
	}

	private void endTask() {
		current = null;
		phase = Phase.FIND;
		search = null;
		path = null;
		target = null;
		miningPos = null;
		blacklist.clear();
		ignoredItems.clear();
		itemTries.clear();
		finalSweep = false;
		exploreCount = 0;
		gotoFails = 0;
		repaths = 0;
		missingTool = false;
		eatTicks = 0;
		status = "Bereit";
	}

	// ------------------------------------------------------------------ Tick

	public void tick(Minecraft mc) {
		LocalPlayer p = mc.player;
		ClientLevel level = mc.level;
		if (p == null || level == null) {
			if (isActive()) {
				queue.clear();
				endTask();
			}
			keysHeld = false;
			return;
		}
		if (current == null) {
			current = queue.poll();
			if (current == null) {
				if (keysHeld) releaseKeys();
				return;
			}
			startTask(p);
		}
		// Während ein Menü offen ist, pausieren
		if (mc.gui.screen() != null) {
			releaseKeys();
			miningPos = null;
			return;
		}
		if (p.isDeadOrDying()) {
			stop("Ich bin gestorben - Aufträge abgebrochen.");
			return;
		}
		if (!p.isCreative() && p.getHealth() <= BotConfig.get().minHealth) {
			stop("Ich habe nur noch wenig Leben und höre lieber auf. Iss etwas und gib mir dann einen neuen Auftrag.");
			return;
		}

		ticks++;
		forward = false;
		jump = false;
		use = false;
		wantLook = false;
		miningPos = null;

		if (p.isInWater() || p.isInLava()) jump = true;

		if (!tickEating(p)) {
			if (current instanceof Task.Mine m) tickMine(mc, p, level, m);
			else if (current instanceof Task.GoTo g) tickGoto(p, level, g);
		}

		if (current != null) {
			applyKeys(mc, p);
			if (ticks % 20 == 0) {
				p.sendOverlayMessage(Component.literal("GrokBot: " + status).withStyle(ChatFormatting.GOLD));
			}
		}
	}

	private void startTask(LocalPlayer p) {
		phase = Phase.FIND;
		blacklist.clear();
		ignoredItems.clear();
		itemTries.clear();
		finalSweep = false;
		exploreCount = 0;
		gotoFails = 0;
		missingTool = false;
		exploreDir = Direction.from2DDataValue(Math.floorMod(Mth.floor(p.getYRot() * 4.0F / 360.0F + 0.5D), 4));
		if (current instanceof Task.Mine m) {
			m.startCount = m.item == null ? 0 : countItem(p, m.item);
			m.mined = 0;
		}
		status = current.label();
		ChatLog.bot("Starte: " + current.label());
	}

	private void finishTask(String msg) {
		ChatLog.bot(msg);
		releaseKeys();
		endTask();
		if (queue.isEmpty()) ChatLog.bot("Alle Aufträge erledigt.");
	}

	// ------------------------------------------------------------------ Abbau-Auftrag

	private void tickMine(Minecraft mc, LocalPlayer p, ClientLevel level, Task.Mine t) {
		int have = progress(p, t);
		status = t.label + ": " + have + "/" + t.count;
		boolean collecting = phase == Phase.PICKUP
				|| ((phase == Phase.SEARCH || phase == Phase.FOLLOW) && purpose == Purpose.ITEM);
		if (have >= t.count && !collecting && !finalSweep) {
			// noch einmal alles in der Nähe einsammeln, dann fertig
			finalSweep = true;
			phase = Phase.PICKUP;
			pickupTicks = 0;
			return;
		}
		if (have >= t.count && !collecting) {
			finishTask("Fertig: " + t.label + " (" + have + "/" + t.count + ")");
			return;
		}
		if (inventoryFull(p, t)) {
			stop("Mein Inventar ist voll (" + have + "/" + t.count + "). Mach Platz, dann mache ich weiter.");
			return;
		}
		switch (phase) {
			case FIND -> findTarget(p, level, t);
			case SEARCH -> stepSearch(p, level);
			case FOLLOW -> followPath(p, level);
			case MINE -> mineTarget(p, level, t);
			case PICKUP -> pickup(p, level, t);
		}
	}

	private int progress(LocalPlayer p, Task.Mine t) {
		return t.item != null ? Math.max(0, countItem(p, t.item) - t.startCount) : t.mined;
	}

	private void findTarget(LocalPlayer p, ClientLevel level, Task.Mine t) {
		BlockPos feet = feet(p);
		List<BlockPos> cands = BlockScan.find(level, feet, BotConfig.get().scanChunks, t.blocks, blacklist, 64);
		for (BlockPos c : cands) {
			BlockState s = level.getBlockState(c);
			if (!WorldUtil.canBreak(level, c)) { // z.B. Lava daneben
				blacklist.add(c.asLong());
				continue;
			}
			if (!p.isCreative() && WorldUtil.findCorrectTool(p, s) == -1) {
				missingTool = true;
				missingToolFor = s;
				blacklist.add(c.asLong());
				continue;
			}
			target = c;
			exploreCount = 0;
			debug("Ziel {} ({}), Spieler {}", c, s.getBlock(), feet);
			if (inReach(p, c)) {
				phase = Phase.MINE;
				mineTicks = 0;
				return;
			}
			double d = Math.sqrt(c.distSqr(feet));
			startSearch(p, level, reachGoal(c), d > 40 ? 30000 : 12000, d > 24, Purpose.TARGET);
			return;
		}
		if (missingTool && cands.isEmpty()) {
			stop("Ich sehe " + missingToolFor.getBlock().getName().getString()
					+ ", habe aber kein passendes Werkzeug dafür (z.B. eine bessere Spitzhacke).");
			return;
		}
		explore(p, level, t);
	}

	private void explore(LocalPlayer p, ClientLevel level, Task.Mine t) {
		debug("Erkunden #{} Richtung {}", exploreCount + 1, exploreDir);
		if (++exploreCount > 30) {
			stop("Ich finde hier keine " + t.label + " mehr. Geh woanders hin und versuch es nochmal.");
			return;
		}
		BlockPos feet = feet(p);
		status = t.label + ": suche ...";
		if (t.targetY != null && Math.abs(feet.getY() - t.targetY) > 2) {
			int ty = t.targetY;
			status = t.label + ": grabe auf Höhe " + ty;
			startSearch(p, level, new PathFinder.Goal() {
				public boolean reached(int x, int y, int z) {
					return Math.abs(y - ty) <= 1;
				}

				public double heuristic(int x, int y, int z) {
					return Math.abs(y - ty) * PathFinder.walkCost();
				}
			}, 20000, true, Purpose.EXPLORE);
			return;
		}
		int dist = t.targetY != null ? 20 : 40;
		int gx = feet.getX() + exploreDir.getStepX() * dist;
		int gz = feet.getZ() + exploreDir.getStepZ() * dist;
		Integer ty = t.targetY;
		startSearch(p, level, new PathFinder.Goal() {
			public boolean reached(int x, int y, int z) {
				double dx = x - gx, dz = z - gz;
				return dx * dx + dz * dz <= 9 && (ty == null || Math.abs(y - ty) <= 2);
			}

			public double heuristic(int x, int y, int z) {
				double dx = x - gx, dz = z - gz;
				double h = Math.sqrt(dx * dx + dz * dz);
				if (ty != null) h += Math.abs(y - ty);
				return h * PathFinder.walkCost();
			}
		}, 20000, true, Purpose.EXPLORE);
	}

	private void mineTarget(LocalPlayer p, ClientLevel level, Task.Mine t) {
		BlockState s = level.getBlockState(target);
		if (!t.blocks.test(s)) {
			t.mined++;
			lastMined = target;
			target = null;
			phase = Phase.PICKUP;
			pickupTicks = 0;
			return;
		}
		if (!inReach(p, target)) {
			phase = Phase.FIND;
			return;
		}
		if (++mineTicks > 20 * 40) {
			blacklist.add(target.asLong());
			target = null;
			phase = Phase.FIND;
			return;
		}
		mine(p, target);
	}

	private void pickup(LocalPlayer p, ClientLevel level, Task.Mine t) {
		pickupTicks++;
		if (pickupTicks > 200) {
			phase = Phase.FIND;
			return;
		}
		if (pickupTicks < 5) return; // der Drop kommt erst ein paar Ticks später beim Client an
		// Rund um den zuletzt abgebauten Block suchen (beim Schlussrundgang um den Spieler)
		Vec3 center = finalSweep || lastMined == null ? p.position() : Vec3.atCenterOf(lastMined);
		ItemEntity best = null;
		double bestScore = Double.MAX_VALUE;
		for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, new AABB(center, center).inflate(6, 4, 6))) {
			if (!e.isAlive() || ignoredItems.contains(e.getId())) continue;
			double score = e.distanceToSqr(p);
			if (t.item != null && e.getItem().is(t.item)) score -= 10000; // das Gesuchte zuerst
			if (score < bestScore) {
				bestScore = score;
				best = e;
			}
		}
		if (best == null) {
			if (pickupTicks > 12) phase = Phase.FIND;
			return;
		}
		BlockPos ip = best.blockPosition();
		BlockPos feet = feet(p);
		if (Math.abs(ip.getX() - feet.getX()) <= 0 && Math.abs(ip.getZ() - feet.getZ()) <= 0 && Math.abs(ip.getY() - feet.getY()) <= 1) {
			moveToward(p, best.getX(), best.getZ(), true);
			if (pickupTicks > 120) ignoredItems.add(best.getId());
			return;
		}
		final int ix = ip.getX(), iy = ip.getY(), iz = ip.getZ();
		final int id = best.getId();
		int tries = itemTries.addTo(id, 1) + 1;
		if (tries > 3) ignoredItems.add(id); // nach drei Versuchen aufgeben
		startSearch(p, level, new PathFinder.Goal() {
			public boolean reached(int x, int y, int z) {
				return x == ix && z == iz && Math.abs(y - iy) <= 1;
			}

			public double heuristic(int x, int y, int z) {
				return Math.sqrt((double) (x - ix) * (x - ix) + (double) (y - iy) * (y - iy) + (double) (z - iz) * (z - iz))
						* PathFinder.walkCost();
			}
		}, 3000, false, Purpose.ITEM);
	}

	// ------------------------------------------------------------------ Gehe-zu-Auftrag

	private void tickGoto(LocalPlayer p, ClientLevel level, Task.GoTo g) {
		BlockPos feet = feet(p);
		BlockPos to = g.pos();
		double dx = feet.getX() - to.getX(), dz = feet.getZ() - to.getZ();
		status = g.label() + " (" + (int) Math.sqrt(dx * dx + dz * dz) + " Blöcke)";
		if (dx * dx + dz * dz <= 2.5 && Math.abs(feet.getY() - to.getY()) <= 2) {
			finishTask("Angekommen bei " + to.getX() + " " + to.getY() + " " + to.getZ() + ".");
			return;
		}
		switch (phase) {
			case SEARCH -> stepSearch(p, level);
			case FOLLOW -> followPath(p, level);
			default -> {
				if (gotoFails > 6) {
					stop("Ich finde keinen Weg nach " + to.getX() + " " + to.getY() + " " + to.getZ() + ".");
					return;
				}
				startSearch(p, level, new PathFinder.Goal() {
					public boolean reached(int x, int y, int z) {
						double ax = x - to.getX(), az = z - to.getZ();
						return ax * ax + az * az <= 2.5 && Math.abs(y - to.getY()) <= 2;
					}

					public double heuristic(int x, int y, int z) {
						return Math.sqrt(to.distSqr(new BlockPos(x, y, z))) * PathFinder.walkCost();
					}
				}, 30000, true, Purpose.GOTO);
			}
		}
	}

	// ------------------------------------------------------------------ Suche

	private PathFinder.Goal reachGoal(BlockPos t) {
		double tx = t.getX() + 0.5, ty = t.getY() + 0.5, tz = t.getZ() + 0.5;
		return new PathFinder.Goal() {
			public boolean reached(int x, int y, int z) {
				double dx = x + 0.5 - tx, dy = y + EYE - ty, dz = z + 0.5 - tz;
				return dx * dx + dy * dy + dz * dz <= REACH * REACH;
			}

			public double heuristic(int x, int y, int z) {
				double dx = x + 0.5 - tx, dy = y + EYE - ty, dz = z + 0.5 - tz;
				return Math.max(0, Math.sqrt(dx * dx + dy * dy + dz * dz) - REACH + 0.5) * PathFinder.walkCost();
			}
		};
	}

	private void startSearch(LocalPlayer p, ClientLevel level, PathFinder.Goal g, int maxNodes, boolean partial, Purpose why) {
		goal = g;
		purpose = why;
		partialOk = partial;
		BlockPos start = feet(p);
		search = new PathFinder(level, p, start, g, maxNodes);
		searchStartH = g.heuristic(start.getX(), start.getY(), start.getZ());
		phase = Phase.SEARCH;
		path = null;
	}

	private void stepSearch(LocalPlayer p, ClientLevel level) {
		if (search == null) {
			phase = Phase.FIND;
			return;
		}
		if (!search.step(2500)) return; // nächsten Tick weiterrechnen
		List<BlockPos> result = search.found() ? search.path() : List.of();
		debug("Suche {} fertig: gefunden={} Laenge={} bestH={} startH={}", purpose, search.found(), result.size(), search.bestHeuristic(), searchStartH);
		if (result.isEmpty() && !search.found() && partialOk
				&& search.bestHeuristic() < searchStartH - 3 * PathFinder.walkCost()) {
			result = search.partialPath();
		}
		BlockPos start = search.start();
		search = null;
		if (search == null && result.isEmpty() && !goal.reached(start.getX(), start.getY(), start.getZ())) {
			onPathFailed();
			return;
		}
		path = result;
		pathIndex = 0;
		pathStart = start;
		nodeTicks = 0;
		phase = Phase.FOLLOW;
	}

	private void repath(LocalPlayer p, ClientLevel level) {
		if (++repaths > 10) {
			repaths = 0;
			onPathFailed();
			return;
		}
		startSearch(p, level, goal, purpose == Purpose.ITEM ? 3000 : 20000, partialOk, purpose);
	}

	private void onPathFailed() {
		path = null;
		switch (purpose) {
			case TARGET -> {
				if (target != null) blacklist.add(target.asLong());
				target = null;
				phase = Phase.FIND;
			}
			case EXPLORE -> {
				exploreDir = random.nextBoolean() ? exploreDir.getClockWise() : exploreDir.getCounterClockWise();
				phase = Phase.FIND;
			}
			case ITEM -> phase = Phase.PICKUP;
			case GOTO -> {
				gotoFails++;
				phase = Phase.FIND;
			}
		}
	}

	private void onPathDone(LocalPlayer p) {
		path = null;
		repaths = 0;
		switch (purpose) {
			case TARGET -> {
				if (target != null && inReach(p, target)) {
					phase = Phase.MINE;
					mineTicks = 0;
				} else {
					phase = Phase.FIND;
				}
			}
			case EXPLORE, GOTO -> phase = Phase.FIND;
			case ITEM -> phase = Phase.PICKUP;
		}
	}

	// ------------------------------------------------------------------ Weg ablaufen

	private void followPath(LocalPlayer p, ClientLevel level) {
		if (path == null) {
			phase = Phase.FIND;
			return;
		}
		if (pathIndex >= path.size()) {
			onPathDone(p);
			return;
		}
		BlockPos feet = feet(p);
		BlockPos prev = pathIndex == 0 ? pathStart : path.get(pathIndex - 1);
		BlockPos next = path.get(pathIndex);

		boolean grounded = p.onGround() || p.isInWater();
		boolean turnAhead = pathIndex + 1 >= path.size() || !sameDir(prev, next, path.get(pathIndex + 1));
		if (feet.equals(next) && grounded && horizDist(p, next) < (turnAhead ? 0.35 : 0.7)) {
			pathIndex++;
			nodeTicks = 0;
			if (pathIndex >= path.size()) {
				onPathDone(p);
				return;
			}
			prev = next;
			next = path.get(pathIndex);
		}

		// vom Weg abgekommen?
		if (!feet.equals(prev) && !feet.equals(next) && !feet.equals(new BlockPos(next.getX(), prev.getY(), next.getZ()))
				&& (horizDist(p, next) > 2.5 || Math.abs(feet.getY() - next.getY()) > 3)) {
			repath(p, level);
			return;
		}
		if (++nodeTicks > 160) {
			repath(p, level);
			return;
		}

		boolean vertical = next.getX() == prev.getX() && next.getZ() == prev.getZ();
		if (vertical && next.getY() < prev.getY() && horizDist(p, prev) > 0.2) {
			// vor dem Runtergraben in die Mitte stellen
			moveToward(p, prev.getX() + 0.5, prev.getZ() + 0.5, true);
			return;
		}

		for (BlockPos b : required(prev, next)) {
			if (WorldUtil.passable(level, b)) continue;
			if (!WorldUtil.canBreak(level, b)) {
				repath(p, level);
				return;
			}
			nodeTicks = Math.min(nodeTicks, 40);
			mine(p, b);
			return;
		}
		if (!vertical && !WorldUtil.canStandOn(level, next.below()) && next.getY() >= prev.getY()) {
			repath(p, level); // Boden ist weg
			return;
		}

		if (vertical) {
			moveToward(p, prev.getX() + 0.5, prev.getZ() + 0.5, true); // fallen lassen
			return;
		}
		moveToward(p, next.getX() + 0.5, next.getZ() + 0.5, turnAhead);
		if (next.getY() > prev.getY() && p.onGround() && horizDist(p, next) < 1.3) jump = true;
	}

	private static boolean sameDir(BlockPos a, BlockPos b, BlockPos c) {
		return b.getX() - a.getX() == c.getX() - b.getX() && b.getZ() - a.getZ() == c.getZ() - b.getZ()
				&& b.getY() == a.getY() && c.getY() == b.getY();
	}

	/** Blöcke, die für den Schritt prev -> next frei sein muessen (oben zuerst, wegen Kies). */
	private static List<BlockPos> required(BlockPos prev, BlockPos next) {
		int dy = next.getY() - prev.getY();
		if (next.getX() == prev.getX() && next.getZ() == prev.getZ()) {
			return dy < 0 ? List.of(next) : List.of();
		}
		if (dy == 0) return List.of(next.above(), next);
		if (dy > 0) return List.of(prev.above(2), next.above(), next);
		BlockPos col = new BlockPos(next.getX(), prev.getY(), next.getZ());
		if (dy == -1) return List.of(col.above(), col, next);
		return List.of(col.above(), col);
	}

	// ------------------------------------------------------------------ Essen

	/** true = dieser Tick gehört dem Essen. */
	private boolean tickEating(LocalPlayer p) {
		int food = p.getFoodData().getFoodLevel();
		if (eatTicks > 0) {
			eatTicks++;
			if (food > eatStartFood || food >= 20 || eatTicks > 80) {
				eatTicks = 0;
				return false;
			}
			use = true;
			return true;
		}
		if (p.isCreative() || food > 6) return false;
		int slot = findFood(p);
		if (slot < 0) return false;
		if (slot >= 9) {
			int hb = WorldUtil.spareHotbarSlot(p);
			swapToHotbar(p, slot, hb);
			slot = hb;
		}
		p.getInventory().setSelectedSlot(slot);
		eatTicks = 1;
		eatStartFood = food;
		status = "esse etwas";
		use = true;
		return true;
	}

	private static int findFood(LocalPlayer p) {
		Inventory inv = p.getInventory();
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (st.isEmpty() || !st.has(DataComponents.FOOD)) continue;
			Item it = st.getItem();
			if (it == Items.ROTTEN_FLESH || it == Items.SPIDER_EYE || it == Items.POISONOUS_POTATO
					|| it == Items.PUFFERFISH || it == Items.CHORUS_FRUIT || it == Items.SUSPICIOUS_STEW) continue;
			return i;
		}
		return -1;
	}

	// ------------------------------------------------------------------ Abbauen

	private void mine(LocalPlayer p, BlockPos pos) {
		Minecraft mc = Minecraft.getInstance();
		BlockState s = mc.level.getBlockState(pos);
		if (!p.isCreative()) selectTool(p, s);
		lookAt(p, Vec3.atCenterOf(pos));
		miningPos = pos;
	}

	private void selectTool(LocalPlayer p, BlockState s) {
		int need = WorldUtil.findCorrectTool(p, s);
		if (need >= 9) {
			int hb = WorldUtil.spareHotbarSlot(p);
			swapToHotbar(p, need, hb);
		}
		int best = WorldUtil.bestHotbarSlot(p, s);
		Inventory inv = p.getInventory();
		if (best < 0) {
			// Hand ist am besten: Werkzeuge schonen, leeren Platz nehmen
			for (int i = 0; i < 9; i++) {
				if (inv.getItem(i).isEmpty()) {
					best = i;
					break;
				}
			}
		}
		if (best >= 0 && inv.getSelectedSlot() != best) inv.setSelectedSlot(best);
	}

	private static void swapToHotbar(LocalPlayer p, int invSlot, int hotbar) {
		Minecraft mc = Minecraft.getInstance();
		// Inventar-Index 9..35 entspricht Slot 9..35 im Spieler-Inventarmenue
		mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, invSlot, hotbar, ContainerInput.SWAP, p);
	}

	/** Vom Mixin in Minecraft.continueAttack aufgerufen. true = wir bauen ab, Vanilla nicht anfassen. */
	public boolean handleAttack(Minecraft mc) {
		if (miningPos == null || current == null || mc.player == null || mc.level == null || mc.gameMode == null) return false;
		if (mc.gui.screen() != null) return false;
		BlockState s = mc.level.getBlockState(miningPos);
		if (s.isAir()) return false;
		Direction face = faceToward(mc.player, miningPos);
		if (mc.gameMode.continueDestroyBlock(miningPos, face)) {
			mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getAttackAnimation(), false);
		}
		return true;
	}

	private static Direction faceToward(LocalPlayer p, BlockPos pos) {
		Vec3 eye = p.getEyePosition();
		Vec3 c = Vec3.atCenterOf(pos);
		return Direction.getApproximateNearest(eye.x - c.x, eye.y - c.y, eye.z - c.z);
	}

	// ------------------------------------------------------------------ Bewegung

	private void moveToward(LocalPlayer p, double tx, double tz, boolean precise) {
		double dx = tx - p.getX(), dz = tz - p.getZ();
		double dist = Math.sqrt(dx * dx + dz * dz);
		if (dist < (precise ? 0.12 : 0.25)) return;
		float yaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F;
		if (!wantLook) {
			wantYaw = yaw;
			wantPitch = 15f;
			wantLook = true;
		}
		if (Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) < 50) forward = true;
	}

	private void lookAt(LocalPlayer p, Vec3 at) {
		Vec3 eye = p.getEyePosition();
		double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
		double h = Math.sqrt(dx * dx + dz * dz);
		wantYaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F;
		wantPitch = (float) -(Mth.atan2(dy, h) * (180.0 / Math.PI));
		wantLook = true;
	}

	private void applyKeys(Minecraft mc, LocalPlayer p) {
		if (wantLook) {
			float dYaw = Math.clamp(Mth.wrapDegrees(wantYaw - p.getYRot()), -40f, 40f);
			float dPitch = Math.clamp(wantPitch - p.getXRot(), -30f, 30f);
			p.setYRot(p.getYRot() + dYaw);
			p.setXRot(Math.clamp(p.getXRot() + dPitch, -90f, 90f));
		}
		Options o = mc.options;
		o.keyUp.setDown(forward);
		o.keyJump.setDown(jump);
		o.keyUse.setDown(use);
		o.keySprint.setDown(false);
		o.keyShift.setDown(false);
		keysHeld = true;
	}

	private void releaseKeys() {
		Minecraft mc = Minecraft.getInstance();
		if (keysHeld && mc.options != null) {
			Options o = mc.options;
			o.keyUp.setDown(false);
			o.keyJump.setDown(false);
			o.keyUse.setDown(false);
			o.keySprint.setDown(false);
			o.keyShift.setDown(false);
		}
		keysHeld = false;
		miningPos = null;
	}

	// ------------------------------------------------------------------ Hilfen

	private static BlockPos feet(LocalPlayer p) {
		return BlockPos.containing(p.getX(), p.getY() + 0.2, p.getZ());
	}

	private static double horizDist(LocalPlayer p, BlockPos b) {
		double dx = b.getX() + 0.5 - p.getX(), dz = b.getZ() + 0.5 - p.getZ();
		return Math.sqrt(dx * dx + dz * dz);
	}

	private static boolean inReach(LocalPlayer p, BlockPos b) {
		return p.getEyePosition().distanceToSqr(Vec3.atCenterOf(b)) <= (REACH + 0.3) * (REACH + 0.3);
	}

	public static int countItem(LocalPlayer p, Item item) {
		Inventory inv = p.getInventory();
		int n = 0;
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (st.is(item)) n += st.getCount();
		}
		return n;
	}

	private static boolean inventoryFull(LocalPlayer p, Task.Mine t) {
		Inventory inv = p.getInventory();
		if (inv.getFreeSlot() >= 0) return false;
		return t.item == null || inv.getSlotWithRemainingSpace(new ItemStack(t.item)) < 0;
	}
}

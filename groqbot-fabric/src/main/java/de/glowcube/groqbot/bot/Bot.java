package de.glowcube.groqbot.bot;

import de.glowcube.groqbot.BotConfig;
import de.glowcube.groqbot.ChatLog;
import de.glowcube.groqbot.seed.OrePredictor;
import de.glowcube.groqbot.seed.SeedManager;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;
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

	private enum Purpose { TARGET, EXPLORE, ITEM, GOTO, CHASE }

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

	// Craften
	private enum CraftPhase { PLAN, PLACE_TABLE, OPEN_TABLE, CRAFT, WAIT_RESULT, COLLECT, CLOSE, RETRIEVE_TABLE, PICKUP_TABLE }

	private CraftPhase craftPhase = CraftPhase.PLAN;
	private int craftWait;
	private boolean craftNeedsTable;
	private BlockPos tablePos;
	private BlockPos placedTable;
	private Item lastSubItem;
	private int sameSubCount;

	// Essen
	private int eatTicks;
	private int eatStartFood;

	// Kampf: wer uns angreift, wird besiegt
	private LivingEntity enemy;
	private int fightTicks;
	private float lastHealth = -1;
	private int chaseFails;
	private BlockPos chaseGoalPos;

	// Erholen bei wenig Leben
	private boolean resting;
	private int restTicks;

	// Jagd nach Essen
	private static final Set<EntityType<?>> FOOD_ANIMALS = Set.of(EntityTypes.COW, EntityTypes.PIG, EntityTypes.SHEEP,
			EntityTypes.CHICKEN, EntityTypes.RABBIT, EntityTypes.MOOSHROOM);
	private LivingEntity prey;
	private Vec3 preyDiedAt;
	private int huntPickup;
	private int huntCooldown;
	private final IntOpenHashSet ignoredMobs = new IntOpenHashSet();

	// Eingaben für diesen Tick
	private boolean forward, jump, use, sprint;
	private float wantYaw, wantPitch;
	private boolean wantLook;
	private boolean keysHeld;
	private String status = "Bereit";
	private int ticks;

	private static final boolean DEBUG = Boolean.getBoolean("groqbot.debug");

	private static void debug(String fmt, Object... args) {
		if (DEBUG) de.glowcube.groqbot.GroqBotClient.LOG.info("[bot] " + fmt, args);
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
		resting = false;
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
		dropSlots.clear();
		blacklist.clear();
		ignoredItems.clear();
		itemTries.clear();
		finalSweep = false;
		exploreCount = 0;
		gotoFails = 0;
		repaths = 0;
		predictedTarget = null;
		predictedDone.clear();
		missingTool = false;
		eatTicks = 0;
		enemy = null;
		fightTicks = 0;
		chaseFails = 0;
		chaseGoalPos = null;
		prey = null;
		preyDiedAt = null;
		ignoredMobs.clear();
		craftPhase = CraftPhase.PLAN;
		craftWait = 0;
		tablePos = null;
		placedTable = null;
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
			lastHealth = -1;
			return;
		}
		float hp = p.getHealth();
		boolean hurt = lastHealth >= 0 && hp < lastHealth - 0.01f;
		lastHealth = hp;
		if (huntCooldown > 0) huntCooldown--;
		if (current == null) {
			current = queue.poll();
			if (current == null) {
				if (keysHeld) releaseKeys();
				return;
			}
			startTask(p);
		}
		// Pause-Menü, GroqBot-Menü, Chat oder Fenster im Hintergrund: einfach weiterspielen.
		// Nur wenn du selbst dein Inventar oder eine Truhe offen hast, wartet der Bot (sonst kommt ihr euch in die Quere).
		Screen screen = mc.gui.screen();
		boolean ownCraftScreen = current instanceof Task.Craft && screen instanceof AbstractContainerScreen<?>;
		if (screen instanceof AbstractContainerScreen<?> && !ownCraftScreen) {
			releaseKeys();
			miningPos = null;
			return;
		}
		if (p.isDeadOrDying()) {
			stop("Ich bin gestorben - Aufträge abgebrochen.");
			return;
		}
		if (hurt && !p.isCreative()) onHurt(p);

		ticks++;
		forward = false;
		jump = false;
		use = false;
		sprint = false;
		wantLook = false;
		miningPos = null;

		if (p.isInWater() || p.isInLava()) jump = true;

		if (tickFight(mc, p, level)) {
			// Verteidigen geht vor
		} else if (tickEating(p, resting && !(current instanceof Task.Hunt) ? 19 : 14)) {
			// isst gerade
		} else if (tickRest(p)) {
			// erholt sich
		} else if (needsFood(p)) {
			ChatLog.bot("Ich habe Hunger, aber nichts zu essen - ich jage kurz ein paar Tiere.");
			pushFront(new Task.Hunt(4, true));
		} else {
			if (current instanceof Task.Mine m) tickMine(mc, p, level, m);
			else if (current instanceof Task.GoTo g) tickGoto(p, level, g);
			else if (current instanceof Task.Craft c) tickCraft(mc, p, level, c);
			else if (current instanceof Task.Hunt h) tickHunt(mc, p, level, h);
			else if (current instanceof Task.Seed sd) tickSeed(p, level, sd);
		}

		if (current != null) {
			applyKeys(mc, p);
			if (screen != null && !ownCraftScreen) actWithScreenOpen(mc, p);
			if (ticks % 20 == 0) {
				p.sendOverlayMessage(Component.literal("GroqBot: " + status).withStyle(ChatFormatting.GOLD));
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
		boolean resumed = false;
		if (current instanceof Task.Mine m) {
			if (m.started) resumed = true;
			else {
				m.startCount = m.item == null ? 0 : countItem(p, m.item);
				m.mined = 0;
				m.started = true;
			}
		} else if (current instanceof Task.Craft c) {
			if (c.target >= 0) resumed = true;
			else c.target = c.absolute ? c.count : countItem(p, c.item) + c.count;
			craftPhase = CraftPhase.PLAN;
		}
		status = current.label();
		ChatLog.bot((resumed ? "Weiter: " : "Starte: ") + current.label());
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
		if (!dropSlots.isEmpty()) {
			tickDrop(p);
			return;
		}
		if (inventoryFull(p, t)) {
			if (planJunkDrop(p, t)) return;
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
		List<BlockPos> cands = BlockScan.find(level, feet, scanRadius(), t.blocks, blacklist, 64);
		for (BlockPos c : cands) {
			BlockState s = level.getBlockState(c);
			if (!WorldUtil.canBreak(level, c)) { // z.B. Lava daneben
				blacklist.add(c.asLong());
				continue;
			}
			if (!p.isCreative() && WorldUtil.findCorrectTool(p, s) == -1) {
				if (craftToolFor(p, t, s)) return;
				missingTool = true;
				missingToolFor = s;
				blacklist.add(c.asLong());
				continue;
			}
			target = c;
			exploreCount = 0;
			predictedTarget = null;
			debug("Ziel {} ({}), Spieler {}", c, s.getBlock(), feet);
			if (inReach(p, c)) {
				phase = Phase.MINE;
				mineTicks = 0;
				return;
			}
			// Liegt das Ziel tief unter uns, erst auf einer Treppe in Richtung Ziel runtergraben
			if (feet.getY() - c.getY() > 6 && startDescent(p, level, c.getY() + 1, c.getX() + 0.5, c.getZ() + 0.5)) {
				status = t.label + ": grabe runter zu " + s.getBlock().getName().getString() + " (Höhe " + c.getY() + ")";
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
		if (cands.isEmpty()) aimAtPredicted(p, level, t);
		explore(p, level, t);
	}

	private void explore(LocalPlayer p, ClientLevel level, Task.Mine t) {
		debug("Erkunden #{} Richtung {}", exploreCount + 1, exploreDir);
		if (++exploreCount > (predictedTarget != null ? 80 : 30)) {
			stop("Ich finde hier keine " + t.label + " mehr. Geh woanders hin und versuch es nochmal.");
			return;
		}
		// Zum Graben in die Tiefe erst eine Spitzhacke besorgen
		if (t.targetY != null && !p.isCreative() && !Recipes.hasAnyPickaxe(p)
				&& craftToolFor(p, t, Blocks.STONE.defaultBlockState())) {
			return;
		}
		BlockPos feet = feet(p);
		status = t.label + (predictedTarget != null ? ": laufe zu Diamanten laut Seed bei " + predictedTarget.toShortString() : ": suche ...");
		if (t.targetY != null && feet.getY() - t.targetY > 2) {
			status = t.label + ": grabe auf die beste Höhe " + t.targetY;
			double fx = feet.getX() + exploreDir.getStepX() * 1000.0, fz = feet.getZ() + exploreDir.getStepZ() * 1000.0;
			if (startDescent(p, level, t.targetY, fx, fz)) return;
		}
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

	// ------------------------------------------------------------------ Seed

	/** Wohin der Bot laut Seed läuft, weil in Sichtweite keine Diamanten sind. */
	private BlockPos predictedTarget;
	private final LongOpenHashSet predictedDone = new LongOpenHashSet();

	/**
	 * Mit bekanntem Seed: der nächste vorhergesagte Diamant-Klumpen außerhalb der geladenen Chunks
	 * bestimmt die Richtung zum Erkunden. Sobald die Chunks dort geladen sind, sieht der Bot die echten Erze.
	 */
	private void aimAtPredicted(LocalPlayer p, ClientLevel level, Task.Mine t) {
		java.util.OptionalLong seed = SeedManager.INSTANCE.seed();
		if (seed.isEmpty() || level.dimension() != net.minecraft.world.level.Level.OVERWORLD
				|| !t.blocks.test(Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState())) {
			predictedTarget = null;
			return;
		}
		BlockPos feet = feet(p);
		if (predictedTarget != null && (level.hasChunk(predictedTarget.getX() >> 4, predictedTarget.getZ() >> 4)
				&& horizDist(p, predictedTarget) < 16 * scanRadius() - 8)) {
			// Chunk geladen und nah genug zum Scannen: hier war nichts (Höhle o.ä.) - nächsten nehmen
			predictedDone.add(predictedTarget.asLong());
			predictedTarget = null;
		}
		if (predictedTarget == null) {
			predictedTarget = nearestPredicted(seed.getAsLong(), level, feet);
			if (predictedTarget != null) {
				debug("Diamant laut Seed bei {}", predictedTarget);
				ChatLog.bot("In Sichtweite sind keine Diamanten - laut Seed liegen welche bei "
						+ predictedTarget.toShortString() + ", ich gehe hin.");
			}
		}
		if (predictedTarget != null) {
			double dx = predictedTarget.getX() - feet.getX(), dz = predictedTarget.getZ() - feet.getZ();
			exploreDir = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST)
					: (dz > 0 ? Direction.SOUTH : Direction.NORTH);
		}
	}

	/** Nächster vorhergesagter Klumpen auf guter Höhe in noch nicht gescannten Chunks. */
	private BlockPos nearestPredicted(long seed, ClientLevel level, BlockPos feet) {
		int pcx = feet.getX() >> 4, pcz = feet.getZ() >> 4, scan = scanRadius();
		BlockPos best = null;
		double bestD = Double.MAX_VALUE;
		for (int r = scan; r <= scan + 12 && best == null; r++) {
			for (int cx = pcx - r; cx <= pcx + r; cx++) {
				for (int cz = pcz - r; cz <= pcz + r; cz++) {
					if (Math.max(Math.abs(cx - pcx), Math.abs(cz - pcz)) != r) continue;
					for (OrePredictor.Spot s : OrePredictor.diamonds(seed, cx, cz, level.getMinY(), level.getHeight())) {
						BlockPos b = s.pos();
						if (b.getY() > -48 || predictedDone.contains(b.asLong())) continue;
						double d = b.distSqr(feet);
						if (d < bestD) {
							bestD = d;
							best = b;
						}
					}
				}
			}
		}
		return best;
	}

	/** Die Welt erkunden, bis SeedCrackerX genug Strukturen, Dungeons und Biome gesehen hat. */
	private void tickSeed(LocalPlayer p, ClientLevel level, Task.Seed s) {
		s.ticks++;
		java.util.OptionalLong seed = SeedManager.INSTANCE.seed();
		if (seed.isPresent()) {
			finishTask("Seed gefunden: " + seed.getAsLong() + " (" + SeedManager.INSTANCE.source() + ")");
			return;
		}
		if (s.ticks > s.maxMinutes * 60 * 20) {
			finishTask("Nach " + s.maxMinutes + " Minuten habe ich den Seed noch nicht (" + SeedManager.progress()
					+ "). Sag einfach nochmal \"finde den Seed\", dann laufe ich weiter.");
			return;
		}
		if (s.ticks % (20 * 60) == 0) ChatLog.bot("Seed-Suche läuft: " + SeedManager.progress());
		status = "Seed suchen (" + SeedManager.progress() + ")";
		if (phase == Phase.SEARCH) {
			stepSearch(p, level);
			return;
		}
		if (phase == Phase.FOLLOW) {
			followPath(p, level);
			return;
		}
		// In langen geraden Strecken laufen: so kommen die meisten neuen Chunks (mit Strukturen und Dungeons) in Sicht.
		// Alle 8 Strecken ein Haken, damit er nicht ewig in eine Richtung läuft.
		if (++s.legs % 8 == 0) exploreDir = exploreDir.getClockWise();
		BlockPos feet = feet(p);
		int gx = feet.getX() + exploreDir.getStepX() * 48;
		int gz = feet.getZ() + exploreDir.getStepZ() * 48;
		startSearch(p, level, new PathFinder.Goal() {
			public boolean reached(int x, int y, int z) {
				double dx = x - gx, dz = z - gz;
				return dx * dx + dz * dz <= 16;
			}

			public double heuristic(int x, int y, int z) {
				double dx = x - gx, dz = z - gz;
				return Math.sqrt(dx * dx + dz * dz) * PathFinder.walkCost();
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
		if (!p.isCreative() && s.requiresCorrectToolForDrops() && WorldUtil.findCorrectTool(p, s) == -1) {
			phase = Phase.FIND; // Werkzeug kaputt gegangen -> FIND craftet ein neues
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
			if (t.item != null && !isJunk(t.item) && isJunk(e.getItem().getItem())) continue; // Kram liegen lassen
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

	// ------------------------------------------------------------------ Werkzeug-Nachschub

	/** Spitzhacke fehlt oder ist kaputt: neue craften (vor den laufenden Auftrag schieben). */
	private boolean craftToolFor(LocalPlayer p, Task.Mine t, BlockState s) {
		if (t.toolCrafts >= 3) return false;
		String[] reason = new String[1];
		Item pick = Recipes.pickaxeFor(p, s, reason);
		if (pick == null) {
			stop(reason[0]);
			return true;
		}
		t.toolCrafts++;
		String name = new ItemStack(pick).getHoverName().getString();
		ChatLog.bot("Mir fehlt eine passende Spitzhacke - ich crafte mir eine: " + name);
		pushFront(new Task.Craft(name + " craften", pick, 1, false, 1));
		return true;
	}

	/** Unterauftrag zuerst erledigen, danach geht der aktuelle Auftrag weiter. */
	private void pushFront(Task sub) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) closeMenu(mc.player);
		queue.addFirst(current);
		releaseKeys();
		endTask();
		current = sub;
		if (mc.player != null) startTask(mc.player);
	}

	// ------------------------------------------------------------------ Craft-Auftrag

	private void tickCraft(Minecraft mc, LocalPlayer p, ClientLevel level, Task.Craft t) {
		int have = countItem(p, t.item);
		String name = new ItemStack(t.item).getHoverName().getString();
		status = "Crafte " + name + ": " + Math.min(have, t.target) + "/" + t.target;
		switch (craftPhase) {
			case PLAN -> craftPlan(p, level, t, have, name);
			case PLACE_TABLE -> placeTable(mc, p, level);
			case OPEN_TABLE -> openTable(mc, p, level);
			case CRAFT -> {
				if (have >= t.target) {
					craftPhase = CraftPhase.CLOSE;
					return;
				}
				AbstractContainerMenu menu = craftMenu(p);
				Recipes.Plan plan = Recipes.plan(p, t.item);
				if (menu == null || plan == null || plan.entry() == null || !plan.entry().canCraft(Recipes.contents(p))) {
					craftPhase = CraftPhase.CLOSE; // neu planen: fehlende Zutaten besorgen
					return;
				}
				mc.gameMode.handlePlaceRecipe(menu.containerId, plan.entry().id(), false);
				craftPhase = CraftPhase.WAIT_RESULT;
				craftWait = 0;
			}
			case WAIT_RESULT -> {
				AbstractContainerMenu menu = craftMenu(p);
				if (menu == null) {
					craftPhase = CraftPhase.PLAN;
					return;
				}
				if (menu.getSlot(0).hasItem()) {
					mc.gameMode.handleContainerInput(menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, p);
					craftPhase = CraftPhase.COLLECT;
					craftWait = 0;
				} else if (++craftWait > 30) {
					closeMenu(p);
					stop("Der Server hat das Rezept für " + name + " nicht angenommen.");
				}
			}
			case COLLECT -> {
				if (++craftWait >= 3) craftPhase = CraftPhase.CRAFT;
			}
			case CLOSE -> {
				// Schliessen gibt Reste aus dem Raster zurueck ins Inventar
				closeMenu(p);
				craftPhase = CraftPhase.PLAN;
				craftWait = 0;
			}
			case RETRIEVE_TABLE -> {
				if (placedTable == null) {
					craftPhase = CraftPhase.PLAN;
					return;
				}
				if (!level.getBlockState(placedTable).is(Blocks.CRAFTING_TABLE) || !inReach(p, placedTable)) {
					lastMined = placedTable;
					placedTable = null;
					pickupTicks = 0;
					craftPhase = CraftPhase.PICKUP_TABLE;
					return;
				}
				status = "baue die Werkbank wieder ab";
				mine(p, placedTable);
			}
			case PICKUP_TABLE -> {
				if (++pickupTicks > 80) {
					craftPhase = CraftPhase.PLAN;
					return;
				}
				if (pickupTicks < 5) return;
				Vec3 c = Vec3.atCenterOf(lastMined);
				List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, new AABB(c, c).inflate(3),
						e -> e.isAlive() && e.getItem().is(Items.CRAFTING_TABLE));
				if (items.isEmpty()) {
					craftPhase = CraftPhase.PLAN;
					return;
				}
				ItemEntity e = items.getFirst();
				moveToward(p, e.getX(), e.getZ(), true);
			}
		}
	}

	private void craftPlan(LocalPlayer p, ClientLevel level, Task.Craft t, int have, String name) {
		if (have >= t.target) {
			if (placedTable != null && level.getBlockState(placedTable).is(Blocks.CRAFTING_TABLE)) {
				craftPhase = CraftPhase.RETRIEVE_TABLE;
				return;
			}
			finishTask("Fertig: " + name + " (" + have + " im Inventar)");
			return;
		}
		Recipes.Plan plan = Recipes.plan(p, t.item);
		if (plan == null) {
			stop("Ich weiß nicht, wie man " + name + " craftet - das Rezept ist noch nicht freigeschaltet.");
			return;
		}
		int crafts = (t.target - have + plan.outCount() - 1) / plan.outCount();
		for (Recipes.Req r : plan.reqs()) {
			int need = r.count() * crafts;
			int avail = Recipes.count(p, r.test());
			if (avail < need) {
				resolveMissing(p, t, r, need - avail, name);
				return;
			}
		}
		if (plan.entry() == null) {
			// Zutaten da, Rezept noch nicht freigeschaltet: kurz auf den Server warten
			status = "warte auf Rezept für " + name;
			if (++craftWait > 60) stop("Das Rezept für " + name + " ist noch nicht freigeschaltet.");
			return;
		}
		craftWait = 0;
		craftNeedsTable = plan.needsTable();
		if (!craftNeedsTable) {
			if (p.containerMenu != p.inventoryMenu) closeMenu(p);
			craftPhase = CraftPhase.CRAFT;
			return;
		}
		if (p.containerMenu instanceof CraftingMenu) {
			craftPhase = CraftPhase.CRAFT;
			return;
		}
		// Werkbank in Reichweite?
		for (BlockPos b : BlockScan.find(level, feet(p), 1, st -> st.is(Blocks.CRAFTING_TABLE), new LongOpenHashSet(), 8)) {
			if (inReach(p, b)) {
				tablePos = b;
				craftPhase = CraftPhase.OPEN_TABLE;
				craftWait = 0;
				return;
			}
		}
		if (countItem(p, Items.CRAFTING_TABLE) > 0) {
			craftPhase = CraftPhase.PLACE_TABLE;
			craftWait = 0;
			return;
		}
		pushSub(t, new Task.Craft("Werkbank craften", Items.CRAFTING_TABLE, 1, true, t.depth + 1));
	}

	/** Fehlende Zutat: craften, wenn es ein Rezept gibt, sonst farmen. */
	private void resolveMissing(LocalPlayer p, Task.Craft t, Recipes.Req r, int missing, String name) {
		if (t.depth >= 6) {
			stop("Das Rezept für " + name + " ist mir zu verschachtelt.");
			return;
		}
		// 1) eine Variante, die sich jetzt craften laesst (z.B. Eichenbretter aus Eichenstaemmen)
		Item craftable = null;
		for (Item opt : r.options()) {
			Recipes.Plan sub = Recipes.plan(p, opt);
			if (sub == null) continue;
			if (sub.entry() != null && sub.entry().canCraft(Recipes.contents(p))) {
				craftable = opt;
				break;
			}
			if (craftable == null && hasIngredientsFor(p, sub)) craftable = opt;
		}
		// 2) nur eine Variante hat ein Rezept (z.B. Stoecke): die craften, Zutaten werden rekursiv besorgt
		if (craftable == null) {
			Item only = null;
			int withPlan = 0;
			for (Item opt : r.options()) {
				if (Recipes.rawGatherTask(opt, 1) != null) continue;
				if (Recipes.plan(p, opt) != null) {
					withPlan++;
					only = opt;
				}
			}
			if (withPlan == 1) craftable = only;
		}
		if (craftable != null) {
			int target = countItem(p, craftable) + missing;
			pushSub(t, new Task.Craft(new ItemStack(craftable).getHoverName().getString() + " craften",
					craftable, target, true, t.depth + 1));
			return;
		}
		// 3) Grundmaterial direkt farmen (Bruchstein, Holz, Kohle ...)
		for (Item opt : r.options()) {
			Task gather = Recipes.rawGatherTask(opt, missing);
			if (gather != null) {
				pushSub(t, gather);
				return;
			}
		}
		// 4) mehrere Varianten (Bretter aus irgendeinem Holz): erst das Rohmaterial holen,
		//    danach entscheidet der naechste Plan, welche Variante passt
		for (Item opt : r.options()) {
			Recipes.Plan sub = Recipes.plan(p, opt);
			if (sub == null) continue;
			for (Recipes.Req sr : sub.reqs()) {
				for (Item o2 : sr.options()) {
					int amount = (missing + sub.outCount() - 1) / sub.outCount() * sr.count();
					Task gather = Recipes.rawGatherTask(o2, amount);
					if (gather != null) {
						pushSub(t, gather);
						return;
					}
				}
			}
		}
		String what = r.options().isEmpty() ? "Zutaten" : new ItemStack(r.options().getFirst()).getHoverName().getString();
		stop("Für " + name + " fehlen mir " + missing + "x " + what + ", und die kann ich nicht selbst besorgen.");
	}

	private static boolean hasIngredientsFor(LocalPlayer p, Recipes.Plan plan) {
		for (Recipes.Req r : plan.reqs()) {
			if (Recipes.count(p, r.test()) < r.count()) return false;
		}
		return true;
	}

	private void pushSub(Task.Craft parent, Task sub) {
		if (++parent.subTasks > 25) {
			stop("Ich komme beim Craften nicht weiter (" + parent.label + ").");
			return;
		}
		Item subItem = sub instanceof Task.Craft c ? c.item : null;
		if (subItem != null && subItem == lastSubItem) {
			if (++sameSubCount > 4) {
				stop("Ich komme beim Craften nicht weiter (" + parent.label + ").");
				return;
			}
		} else {
			sameSubCount = 0;
		}
		lastSubItem = subItem;
		pushFront(sub);
	}

	private AbstractContainerMenu craftMenu(LocalPlayer p) {
		if (craftNeedsTable) return p.containerMenu instanceof CraftingMenu cm ? cm : null;
		return p.containerMenu == p.inventoryMenu ? p.inventoryMenu : null;
	}

	private void placeTable(Minecraft mc, LocalPlayer p, ClientLevel level) {
		BlockPos feet = feet(p);
		BlockPos spot = null;
		for (Direction d : Direction.Plane.HORIZONTAL) {
			BlockPos c = feet.relative(d);
			if (!level.getBlockState(c).canBeReplaced() || !level.getFluidState(c).isEmpty()) continue;
			if (!WorldUtil.canStandOn(level, c.below())) continue;
			if (p.getBoundingBox().intersects(new AABB(c))) continue;
			spot = c;
			break;
		}
		if (spot == null) {
			// eingeklemmt (Tunnel): einen Block neben den Fuessen wegbauen
			for (Direction d : Direction.Plane.HORIZONTAL) {
				BlockPos c = feet.relative(d);
				if (WorldUtil.canStandOn(level, c.below()) && WorldUtil.canBreak(level, c) && !level.getBlockState(c).isAir()) {
					mine(p, c);
					if (++craftWait > 400) stop("Ich finde keinen Platz für die Werkbank.");
					return;
				}
			}
			stop("Ich finde keinen Platz für die Werkbank.");
			return;
		}
		int slot = hotbarSlotOf(p, Items.CRAFTING_TABLE);
		if (slot < 0) {
			craftPhase = CraftPhase.PLAN;
			return;
		}
		p.getInventory().setSelectedSlot(slot);
		lookAt(p, Vec3.atBottomCenterOf(spot));
		snapLook(p);
		BlockHitResult hit = new BlockHitResult(Vec3.atBottomCenterOf(spot), Direction.UP, spot.below(), false);
		mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
		p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
		tablePos = spot;
		placedTable = spot;
		craftPhase = CraftPhase.OPEN_TABLE;
		craftWait = 0;
	}

	private void openTable(Minecraft mc, LocalPlayer p, ClientLevel level) {
		if (p.containerMenu instanceof CraftingMenu) {
			craftPhase = CraftPhase.CRAFT;
			return;
		}
		if (++craftWait > 100) {
			stop("Die Werkbank lässt sich nicht öffnen.");
			return;
		}
		if (tablePos == null || !level.getBlockState(tablePos).is(Blocks.CRAFTING_TABLE)) {
			if (craftWait > 40) craftPhase = CraftPhase.PLAN; // Platzieren hat nicht geklappt
			return;
		}
		if (craftWait % 20 == 1) {
			lookAt(p, Vec3.atCenterOf(tablePos));
			snapLook(p);
			Direction face = faceToward(p, tablePos);
			Vec3 hitVec = Vec3.atCenterOf(tablePos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
			mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hitVec, face, tablePos, false));
		}
	}

	/** Item in die Hotbar holen; liefert den Hotbar-Platz oder -1. */
	private static int hotbarSlotOf(LocalPlayer p, Item item) {
		Inventory inv = p.getInventory();
		for (int i = 0; i < 9; i++) if (inv.getItem(i).is(item)) return i;
		for (int i = 9; i < 36; i++) {
			if (inv.getItem(i).is(item)) {
				int hb = WorldUtil.spareHotbarSlot(p);
				swapToHotbar(p, i, hb);
				return hb;
			}
		}
		return -1;
	}

	private void snapLook(LocalPlayer p) {
		p.setYRot(wantYaw);
		p.setXRot(Math.clamp(wantPitch, -90f, 90f));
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
		startSearch(p, level, goal, purpose == Purpose.ITEM || purpose == Purpose.CHASE ? 4000 : 20000, partialOk, purpose);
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
			case CHASE -> {
				chaseFails++;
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
			case EXPLORE, GOTO, CHASE -> phase = Phase.FIND;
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
	private boolean tickEating(LocalPlayer p, int hungryAt) {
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
		if (p.isCreative() || food > hungryAt) return false;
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

	/** Bestes essbares Item (am meisten Hunger, rohes Hühnchen nur zur Not). */
	private static int findFood(LocalPlayer p) {
		Inventory inv = p.getInventory();
		int best = -1;
		double bestScore = -1;
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (!isGoodFood(st)) continue;
			double score = st.get(DataComponents.FOOD).nutrition();
			if (st.is(Items.CHICKEN)) score -= 10;
			if (score > bestScore) {
				bestScore = score;
				best = i;
			}
		}
		return best;
	}

	private static boolean isGoodFood(ItemStack st) {
		if (st.isEmpty() || !st.has(DataComponents.FOOD)) return false;
		Item it = st.getItem();
		return it != Items.ROTTEN_FLESH && it != Items.SPIDER_EYE && it != Items.POISONOUS_POTATO
				&& it != Items.PUFFERFISH && it != Items.CHORUS_FRUIT && it != Items.SUSPICIOUS_STEW;
	}

	private static int foodCount(LocalPlayer p) {
		Inventory inv = p.getInventory();
		int n = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (isGoodFood(st)) n += st.getCount();
		}
		return n;
	}

	// ------------------------------------------------------------------ Verteidigen

	/** Wir haben Leben verloren: wer war das? */
	private void onHurt(LocalPlayer p) {
		DamageSource src = p.getLastDamageSource();
		Entity e = src == null ? null : src.getEntity();
		if (!(e instanceof LivingEntity attacker) || attacker == p || !attacker.isAlive() || attacker.distanceToSqr(p) > 32 * 32) return;
		if (enemy == null) {
			startFight(p, attacker);
		} else if (attacker != enemy && attacker.distanceToSqr(p) < enemy.distanceToSqr(p)) {
			enemy = attacker; // der nähere Angreifer zuerst
			chaseFails = 0;
		}
	}

	private void startFight(LocalPlayer p, LivingEntity attacker) {
		if (p.containerMenu != p.inventoryMenu) closeMenu(p);
		enemy = attacker;
		fightTicks = 0;
		chaseFails = 0;
		chaseGoalPos = null;
		eatTicks = 0;
		search = null;
		path = null;
		phase = Phase.FIND;
		ChatLog.bot(name(attacker) + " greift mich an - ich wehre mich!");
	}

	/** true = dieser Tick gehört dem Kampf. */
	private boolean tickFight(Minecraft mc, LocalPlayer p, ClientLevel level) {
		if (enemy == null) return false;
		if (!enemy.isAlive() || enemy.isRemoved()) {
			if (enemy.isDeadOrDying()) ChatLog.bot(name(enemy) + " besiegt.");
			LivingEntity next = nearbyAttacker(p, level);
			if (next == null) {
				endFight(p, level);
				return false;
			}
			enemy = next;
			chaseFails = 0;
			chaseGoalPos = null;
			ChatLog.bot("Da ist noch " + name(next) + ".");
		}
		if (++fightTicks > 20 * 45 || enemy.distanceToSqr(p) > 32 * 32 || chaseFails > 4) {
			ChatLog.bot("Ich komme nicht an " + name(enemy) + " heran und mache weiter.");
			endFight(p, level);
			return false;
		}
		if (p.containerMenu != p.inventoryMenu) closeMenu(p);
		status = "kämpfe gegen " + name(enemy);
		chase(mc, p, level, enemy);
		return true;
	}

	private void endFight(LocalPlayer p, ClientLevel level) {
		enemy = null;
		search = null;
		path = null;
		chaseGoalPos = null;
		phase = Phase.FIND;
		if (current instanceof Task.Craft) {
			craftPhase = CraftPhase.PLAN;
			// zur eigenen Werkbank zurück, falls wir weggelaufen sind
			if (placedTable != null && level.getBlockState(placedTable).is(Blocks.CRAFTING_TABLE) && !inReach(p, placedTable)) {
				BlockPos back = placedTable;
				pushFront(new Task.GoTo("zurück zur Werkbank", back));
			}
		}
	}

	/** Weitere Monster, die uns gerade angreifen wollen. */
	private LivingEntity nearbyAttacker(LocalPlayer p, ClientLevel level) {
		LivingEntity best = null;
		double bestD = Double.MAX_VALUE;
		for (Mob m : level.getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(10, 4, 10))) {
			if (!(m instanceof Enemy) || !m.isAlive()) continue;
			boolean neutral = m.getType() == EntityTypes.ENDERMAN || m.getType() == EntityTypes.ZOMBIFIED_PIGLIN
					|| m.getType() == EntityTypes.PIGLIN;
			double d = m.distanceToSqr(p);
			if (!m.isAggressive() && (neutral || d > 9)) continue;
			if (!p.hasLineOfSight(m)) continue;
			if (d < bestD) {
				bestD = d;
				best = m;
			}
		}
		return best;
	}

	/** Zum Entity laufen und zuschlagen, sobald es in Reichweite ist. */
	private void chase(Minecraft mc, LocalPlayer p, ClientLevel level, LivingEntity e) {
		selectWeapon(p);
		boolean sees = p.hasLineOfSight(e);
		double d2 = e.distanceToSqr(p);
		boolean inRange = p.isWithinEntityInteractionRange(e, 0);
		if (sees && (d2 < 7 * 7 && Math.abs(e.getY() - p.getY()) < 2.5 || inRange)) {
			// direkt drauf zu
			if (phase == Phase.SEARCH || phase == Phase.FOLLOW) {
				search = null;
				path = null;
				phase = Phase.FIND;
			}
			chaseGoalPos = null;
			lookAt(p, e.getBoundingBox().getCenter());
			if (!inRange || d2 > 2.2 * 2.2) {
				if (safeAhead(p, level, e.getX(), e.getZ())) {
					moveToward(p, e.getX(), e.getZ(), false);
					if (p.horizontalCollision && p.onGround()) jump = true;
					sprint = d2 > 9 && p.getFoodData().getFoodLevel() > 6;
				}
			}
			if (inRange) tryHit(mc, p, e);
			return;
		}
		// per Weg hin (auch um Ecken und durch Wände graben)
		BlockPos ep = e.blockPosition();
		if (phase == Phase.SEARCH && purpose == Purpose.CHASE) {
			stepSearch(p, level);
		} else if (phase == Phase.FOLLOW && purpose == Purpose.CHASE
				&& (chaseGoalPos == null || ep.distSqr(chaseGoalPos) <= 16)) {
			followPath(p, level);
		} else {
			chaseGoalPos = ep;
			final int tx = ep.getX(), ty = ep.getY(), tz = ep.getZ();
			startSearch(p, level, new PathFinder.Goal() {
				public boolean reached(int x, int y, int z) {
					double dx = x - tx, dz = z - tz;
					return dx * dx + dz * dz <= 4 && Math.abs(y - ty) <= 1;
				}

				public double heuristic(int x, int y, int z) {
					return Math.sqrt((double) (x - tx) * (x - tx) + (double) (y - ty) * (y - ty) + (double) (z - tz) * (z - tz))
							* PathFinder.walkCost();
				}
			}, 4000, true, Purpose.CHASE);
		}
		if (inRange && sees) tryHit(mc, p, e);
	}

	private void tryHit(Minecraft mc, LocalPlayer p, LivingEntity e) {
		if (p.getAttackStrengthScale(0.5f) < 0.95f) return; // volle Kraft abwarten
		if (Math.abs(Mth.wrapDegrees(wantYaw - p.getYRot())) > 45) return; // erst hinschauen
		mc.gameMode.attack(p, e);
		p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), false);
	}

	/** Schwert nehmen, sonst irgendein Werkzeug, sonst Faust. */
	private void selectWeapon(LocalPlayer p) {
		int slot = WorldUtil.bestWeaponSlot(p);
		if (slot < 0) return;
		if (slot >= 9) {
			int hb = WorldUtil.spareHotbarSlot(p);
			swapToHotbar(p, slot, hb);
			slot = hb;
		}
		Inventory inv = p.getInventory();
		if (inv.getSelectedSlot() != slot) inv.setSelectedSlot(slot);
	}

	/** Beim direkten Hinterherlaufen nicht in Lava oder tiefe Löcher rennen. */
	private static boolean safeAhead(LocalPlayer p, ClientLevel level, double tx, double tz) {
		double dx = tx - p.getX(), dz = tz - p.getZ();
		double len = Math.sqrt(dx * dx + dz * dz);
		if (len < 0.01) return true;
		BlockPos ahead = BlockPos.containing(p.getX() + dx / len * 0.9, p.getY() + 0.2, p.getZ() + dz / len * 0.9);
		if (WorldUtil.isDangerous(level.getBlockState(ahead)) || WorldUtil.isDangerous(level.getBlockState(ahead.above()))) return false;
		for (int i = 1; i <= 4; i++) {
			BlockState below = level.getBlockState(ahead.below(i));
			if (WorldUtil.isDangerous(below)) return false;
			if (!below.getCollisionShape(level, ahead.below(i)).isEmpty()) return true;
		}
		return false; // mehr als 3 Blöcke tief
	}

	private static String name(Entity e) {
		return e.getName().getString();
	}

	// ------------------------------------------------------------------ Erholen und Essen besorgen

	/** Wenig Leben: stehen bleiben, essen und warten, bis wieder genug Leben da ist. */
	private boolean tickRest(LocalPlayer p) {
		if (p.isCreative() || current instanceof Task.Hunt) return false;
		float hp = p.getHealth(), max = p.getMaxHealth();
		int min = BotConfig.get().minHealth;
		if (!resting) {
			if (hp > min) return false;
			resting = true;
			restTicks = 0;
			ChatLog.bot("Ich habe nur noch wenig Leben - ich erhole mich kurz.");
		}
		int food = p.getFoodData().getFoodLevel();
		if (hp >= Math.min(max, min + 8) || ++restTicks > 20 * 90) {
			resting = false;
			ChatLog.bot("Wieder fit - weiter geht's.");
			return false;
		}
		if (food < 18 && findFood(p) < 0) {
			// ohne Essen heilt man nicht: erst Essen besorgen
			if (huntCooldown <= 0) {
				ChatLog.bot("Zum Heilen brauche ich Essen - ich jage kurz ein paar Tiere.");
				pushFront(new Task.Hunt(4, true));
				return true;
			}
			resting = false;
			return false;
		}
		status = "erhole mich (" + Math.round(hp) + "/" + Math.round(max) + " Leben)";
		return true;
	}

	private boolean needsFood(LocalPlayer p) {
		if (p.isCreative() || current instanceof Task.Hunt || huntCooldown > 0) return false;
		if (current instanceof Task.Craft && craftPhase != CraftPhase.PLAN) return false; // erst fertig craften
		return p.getFoodData().getFoodLevel() <= 12 && findFood(p) < 0;
	}

	private void tickHunt(Minecraft mc, LocalPlayer p, ClientLevel level, Task.Hunt h) {
		int have = foodCount(p);
		status = "Essen besorgen: " + have + "/" + h.count;
		if (preyDiedAt == null && have >= h.count) {
			finishTask(h.auto ? "Genug Essen dabei (" + have + ") - weiter geht's." : "Fertig: " + have + " Essen im Inventar.");
			return;
		}
		if (++h.ticks > 20 * 180 || h.kills >= h.count + 6) {
			endHunt(have > 0 ? "Ich habe erst " + have + " Essen gefunden, das muss reichen."
					: "Ich finde hier keine Tiere zum Jagen.");
			return;
		}
		// Drops des erlegten Tiers einsammeln
		if (preyDiedAt != null) {
			if (++huntPickup > 100) {
				preyDiedAt = null;
				return;
			}
			if (huntPickup < 6) return; // Drops kommen ein paar Ticks später an
			Vec3 c = preyDiedAt;
			ItemEntity item = null;
			double bestD = Double.MAX_VALUE;
			for (ItemEntity it : level.getEntitiesOfClass(ItemEntity.class, new AABB(c, c).inflate(5, 3, 5),
					it -> it.isAlive() && it.getItem().has(DataComponents.FOOD))) {
				double d = it.distanceToSqr(p);
				if (d < bestD) {
					bestD = d;
					item = it;
				}
			}
			if (item == null) {
				if (huntPickup > 15) preyDiedAt = null;
				return;
			}
			if (safeAhead(p, level, item.getX(), item.getZ())) {
				moveToward(p, item.getX(), item.getZ(), true);
				if (p.horizontalCollision && p.onGround()) jump = true;
			}
			return;
		}
		if (prey != null && (!prey.isAlive() || prey.isRemoved())) {
			if (prey.isDeadOrDying()) {
				h.kills++;
				preyDiedAt = prey.position();
				huntPickup = 0;
			}
			prey = null;
			search = null;
			path = null;
			phase = Phase.FIND;
			return;
		}
		if (prey == null || ticks % 40 == 0 && (phase == Phase.FOLLOW || phase == Phase.SEARCH) && purpose == Purpose.EXPLORE) {
			LivingEntity found = findPrey(p, level);
			if (found != null) {
				if (found != prey) {
					search = null;
					path = null;
					phase = Phase.FIND;
					chaseFails = 0;
					chaseGoalPos = null;
				}
				prey = found;
				exploreCount = 0;
			}
		}
		if (prey == null) {
			huntExplore(p, level);
			return;
		}
		if (chaseFails > 3) {
			ignoredMobs.add(prey.getId());
			prey = null;
			search = null;
			path = null;
			phase = Phase.FIND;
			return;
		}
		status = "jage " + name(prey) + " (" + have + "/" + h.count + " Essen)";
		chase(mc, p, level, prey);
	}

	private LivingEntity findPrey(LocalPlayer p, ClientLevel level) {
		LivingEntity best = null;
		double bestScore = Double.MAX_VALUE;
		for (Animal a : level.getEntitiesOfClass(Animal.class, p.getBoundingBox().inflate(48, 16, 48))) {
			if (!FOOD_ANIMALS.contains(a.getType()) || !a.isAlive() || a.isBaby() || ignoredMobs.contains(a.getId())) continue;
			double score = a.distanceToSqr(p);
			if (a.getType() == EntityTypes.CHICKEN) score *= 2; // Hühnchen roh ist nicht so gut
			if (a.getType() == EntityTypes.RABBIT) score *= 3; // schwer zu fangen
			if (score < bestScore) {
				bestScore = score;
				best = a;
			}
		}
		return best;
	}

	private void huntExplore(LocalPlayer p, ClientLevel level) {
		if (phase == Phase.SEARCH && purpose == Purpose.EXPLORE) {
			stepSearch(p, level);
			return;
		}
		if (phase == Phase.FOLLOW && purpose == Purpose.EXPLORE) {
			followPath(p, level);
			return;
		}
		if (++exploreCount > 12) {
			endHunt("Ich finde hier keine Tiere zum Jagen.");
			return;
		}
		status = "suche Tiere zum Jagen ...";
		BlockPos feet = feet(p);
		int gx = feet.getX() + exploreDir.getStepX() * 40;
		int gz = feet.getZ() + exploreDir.getStepZ() * 40;
		startSearch(p, level, new PathFinder.Goal() {
			public boolean reached(int x, int y, int z) {
				double dx = x - gx, dz = z - gz;
				return dx * dx + dz * dz <= 9;
			}

			public double heuristic(int x, int y, int z) {
				double dx = x - gx, dz = z - gz;
				return Math.sqrt(dx * dx + dz * dz) * PathFinder.walkCost();
			}
		}, 20000, true, Purpose.EXPLORE);
	}

	/** Jagd abbrechen; der unterbrochene Auftrag läuft danach weiter. */
	private void endHunt(String msg) {
		huntCooldown = 20 * 120; // erst in zwei Minuten wieder versuchen
		resting = false;
		ChatLog.bot(msg);
		releaseKeys();
		endTask();
	}

	// ------------------------------------------------------------------ Treppe nach unten

	/** Suchradius: Einstellung, sonst die Sichtweite (alles, was der Client kennt), höchstens 12 Chunks. */
	private static int scanRadius() {
		int cfg = BotConfig.get().scanChunks;
		if (cfg > 0) return cfg;
		return Math.clamp(Minecraft.getInstance().options.getEffectiveRenderDistance(), 4, 12);
	}

	/**
	 * Gräbt eine Treppe (1 vor, 1 runter) in Richtung (towardX, towardZ) bis auf Höhe targetY.
	 * Viel schneller und sicherer als die Wegsuche, die lieber oben herumläuft. Meidet Lava, Wasser und Löcher.
	 */
	private boolean startDescent(LocalPlayer p, ClientLevel level, int targetY, double towardX, double towardZ) {
		BlockPos cur = feet(p);
		int steps = Math.min(cur.getY() - targetY, 32);
		if (steps < 2) return false;
		double dx = towardX - (cur.getX() + 0.5), dz = towardZ - (cur.getZ() + 0.5);
		Direction dir = Math.abs(dx) < 0.5 && Math.abs(dz) < 0.5 ? exploreDir
				: Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
		List<BlockPos> list = new java.util.ArrayList<>();
		BlockPos prev = cur;
		int turns = 0;
		while (list.size() < steps) {
			// unterwegs zur Seite schwenken, wenn das Ziel seitlich liegt (bleibt eine gerade Treppe pro Achse)
			BlockPos next = prev.relative(dir).below();
			if (descentStepSafe(level, prev, next)) {
				list.add(next);
				prev = next;
				turns = 0;
				continue;
			}
			if (++turns > 3) break;
			dir = dir.getClockWise();
		}
		if (list.isEmpty()) return false;
		final int ty = targetY;
		goal = new PathFinder.Goal() {
			public boolean reached(int x, int y, int z) {
				return y <= ty + 1;
			}

			public double heuristic(int x, int y, int z) {
				return Math.max(0, y - ty) * PathFinder.walkCost();
			}
		};
		search = null;
		purpose = Purpose.EXPLORE;
		partialOk = true;
		path = list;
		pathIndex = 0;
		pathStart = cur;
		nodeTicks = 0;
		phase = Phase.FOLLOW;
		debug("Treppe runter: {} Stufen Richtung {} bis Höhe {}", list.size(), dir, targetY);
		return true;
	}

	/** Darf man von prev schräg nach unten auf next gehen? Alle drei Blöcke abbaubar, fester Boden, nichts Gefährliches. */
	private static boolean descentStepSafe(ClientLevel level, BlockPos prev, BlockPos next) {
		BlockPos col = new BlockPos(next.getX(), prev.getY(), next.getZ());
		for (BlockPos b : new BlockPos[] {col.above(), col, next}) {
			BlockState s = level.getBlockState(b);
			if (!s.getFluidState().isEmpty() || WorldUtil.isDangerous(s)) return false;
			if (!WorldUtil.passable(level, b) && !WorldUtil.canBreak(level, b)) return false;
		}
		return WorldUtil.canStandOn(level, next.below());
	}

	// ------------------------------------------------------------------ Kram wegwerfen

	/** Wertloses Zeug, das der Bot bei vollem Inventar wegwirft - das Unwichtigste zuerst. */
	private static final List<Item> JUNK = List.of(
			Items.DIRT, Items.COARSE_DIRT, Items.ROOTED_DIRT, Items.GRAVEL, Items.NETHERRACK, Items.TUFF,
			Items.GRANITE, Items.DIORITE, Items.ANDESITE, Items.CALCITE, Items.DRIPSTONE_BLOCK, Items.POINTED_DRIPSTONE,
			Items.SMOOTH_BASALT, Items.SAND, Items.RED_SAND, Items.SANDSTONE, Items.FLINT, Items.ROTTEN_FLESH,
			Items.MOSS_BLOCK, Items.MUD, Items.CLAY_BALL, Items.DEEPSLATE, Items.STONE, Items.COBBLED_DEEPSLATE,
			Items.COBBLESTONE);
	private final Deque<Integer> dropSlots = new ArrayDeque<>();
	private int dropWait;

	private static boolean isJunk(Item it) {
		return JUNK.contains(it);
	}

	/** Inventar voll: wertlose Stapel zum Wegwerfen auswählen. true = es wird geworfen. */
	private boolean planJunkDrop(LocalPlayer p, Task.Mine t) {
		if (!BotConfig.get().dropJunk || t.item == null || isJunk(t.item)) return false;
		if (p.containerMenu != p.inventoryMenu) return false;
		Inventory inv = p.getInventory();
		// eine Stapel Bruchstein behalten (für Steinwerkzeuge)
		int cobbleStacks = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack st = inv.getItem(i);
			if (st.is(Items.COBBLESTONE) || st.is(Items.COBBLED_DEEPSLATE)) cobbleStacks++;
		}
		List<Integer> slots = new java.util.ArrayList<>();
		for (Item junk : JUNK) {
			for (int i = 0; i < 36; i++) {
				ItemStack st = inv.getItem(i);
				if (!st.is(junk)) continue;
				if ((junk == Items.COBBLESTONE || junk == Items.COBBLED_DEEPSLATE) && cobbleStacks <= 1) continue;
				if (junk == Items.COBBLESTONE || junk == Items.COBBLED_DEEPSLATE) cobbleStacks--;
				slots.add(i);
			}
		}
		if (slots.isEmpty()) return false;
		// gleich ein paar Plätze frei machen, nicht nur einen
		int n = Math.min(slots.size(), 4);
		java.util.Map<String, Integer> names = new java.util.LinkedHashMap<>();
		for (int k = 0; k < n; k++) {
			ItemStack st = inv.getItem(slots.get(k));
			names.merge(st.getHoverName().getString(), st.getCount(), Integer::sum);
			dropSlots.add(slots.get(k));
		}
		StringBuilder sb = new StringBuilder();
		names.forEach((name, cnt) -> sb.append(sb.isEmpty() ? "" : ", ").append(cnt).append("x ").append(name));
		ChatLog.bot("Inventar voll - ich werfe Kram weg: " + sb);
		// nach hinten drehen, damit der Kram nicht vor den Füßen liegt
		wantYaw = p.getYRot() + 180f;
		wantPitch = 10f;
		snapLook(p);
		dropWait = 2; // erst muss der Server die neue Blickrichtung kennen
		status = "werfe Kram weg";
		return true;
	}

	private void tickDrop(LocalPlayer p) {
		status = "werfe Kram weg";
		wantLook = false;
		if (dropWait-- > 0) return;
		int slot = dropSlots.poll();
		int menuSlot = slot < 9 ? 36 + slot : slot; // Hotbar liegt im Spielerinventar-Menü auf 36..44
		Minecraft.getInstance().gameMode.handleContainerInput(p.inventoryMenu.containerId, menuSlot, 1, ContainerInput.THROW, p);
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
		BlockState s = mc.level.getBlockState(miningPos);
		if (s.isAir()) return false;
		Direction face = faceToward(mc.player, miningPos);
		if (mc.gameMode.continueDestroyBlock(miningPos, face)) {
			mc.player.swing(InteractionHand.MAIN_HAND, mc.player.getMainHandItem().getAttackAnimation(), false);
		}
		return true;
	}

	/**
	 * Ist ein Menü offen, ruft Minecraft das Abbauen und Benutzen (Essen) nicht selbst auf.
	 * Dann macht der Bot das hier direkt.
	 */
	private void actWithScreenOpen(Minecraft mc, LocalPlayer p) {
		if (mc.gameMode == null) return;
		if (miningPos != null) handleAttack(mc);
		if (use) {
			if (!p.isUsingItem()) mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
		} else if (p.isUsingItem()) {
			mc.gameMode.releaseUsingItem(p);
		}
	}

	/** Vom Mixin aufgerufen: Werkbank ohne eigenes Fenster öffnen, wenn gerade ein Menü von dir offen ist. */
	public boolean openMenuHidden(Minecraft mc, MenuType<?> type, int id) {
		LocalPlayer p = mc.player;
		if (p == null || !(current instanceof Task.Craft) || craftPhase != CraftPhase.OPEN_TABLE) return false;
		Screen s = mc.gui.screen();
		if (s == null || s instanceof AbstractContainerScreen<?>) return false;
		p.containerMenu = type.create(id, p.getInventory());
		return true;
	}

	/** Container schließen, ohne dabei dein offenes Menü zuzumachen. */
	private static void closeMenu(LocalPlayer p) {
		Minecraft mc = Minecraft.getInstance();
		Screen s = mc.gui.screen();
		if (s == null || s instanceof AbstractContainerScreen<?>) {
			p.closeContainer();
			return;
		}
		p.connection.send(new ServerboundContainerClosePacket(p.containerMenu.containerId));
		p.containerMenu = p.inventoryMenu;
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
		o.keySprint.setDown(sprint && forward);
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

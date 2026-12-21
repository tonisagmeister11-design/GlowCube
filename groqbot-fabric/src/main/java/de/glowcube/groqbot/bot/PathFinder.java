package de.glowcube.groqbot.bot;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/**
 * A*-Suche über Fussblock-Positionen. Laeuft verteilt über mehrere Ticks
 * (step), damit das Spiel nicht ruckelt.
 *
 * Züge: geradeaus, eine Stufe hoch, bis zu drei Blöcke runter, senkrecht
 * runtergraben. Blöcke im Weg duerfen abgebaut werden (kostet Zeit).
 */
public final class PathFinder {
	public interface Goal {
		boolean reached(int x, int y, int z);

		double heuristic(int x, int y, int z);
	}

	private static final double WALK = 4.6; // Ticks pro Block zu Fuss
	private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

	private record Entry(Node node, double f) {}

	private static final class Node {
		final int x, y, z;
		double g, f, h;
		Node parent;
		boolean closed;

		Node(int x, int y, int z) {
			this.x = x;
			this.y = y;
			this.z = z;
		}
	}

	private final Level level;
	private final LocalPlayer player;
	private final Goal goal;
	private final int maxNodes;
	private final BlockPos start;
	private final PriorityQueue<Entry> open = new PriorityQueue<>((a, b) -> Double.compare(a.f(), b.f()));
	private final Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<>();
	private final Long2ObjectOpenHashMap<Double> breakCache = new Long2ObjectOpenHashMap<>();
	private Node best;
	private Node found;
	private boolean done;
	private int expanded;

	public PathFinder(Level level, LocalPlayer player, BlockPos start, Goal goal, int maxNodes) {
		this.level = level;
		this.player = player;
		this.goal = goal;
		this.maxNodes = maxNodes;
		this.start = start.immutable();
		Node n = new Node(start.getX(), start.getY(), start.getZ());
		n.h = goal.heuristic(n.x, n.y, n.z);
		n.f = n.h;
		nodes.put(BlockPos.asLong(n.x, n.y, n.z), n);
		open.add(new Entry(n, n.f));
		best = n;
	}

	public BlockPos start() {
		return start;
	}

	/** Rechnet hoechstens budget Knoten. true = fertig (gefunden oder aufgegeben). */
	public boolean step(int budget) {
		if (done) return true;
		while (budget-- > 0) {
			Entry e = open.poll();
			if (e == null || expanded >= maxNodes) {
				done = true;
				return true;
			}
			Node n = e.node();
			if (n.closed || e.f() != n.f) continue;
			n.closed = true;
			expanded++;
			if (goal.reached(n.x, n.y, n.z)) {
				found = n;
				done = true;
				return true;
			}
			if (n.h < best.h) best = n;
			expand(n);
		}
		return false;
	}

	public boolean isDone() {
		return done;
	}

	public boolean found() {
		return found != null;
	}

	/** Ganzer Weg (ohne Startpunkt) - oder leer. */
	public List<BlockPos> path() {
		return build(found);
	}

	/** Weg zum Knoten, der dem Ziel am nächsten kam - für lange Strecken. */
	public List<BlockPos> partialPath() {
		return best == null || best.parent == null ? List.of() : build(best);
	}

	public double bestHeuristic() {
		return best == null ? Double.MAX_VALUE : best.h;
	}

	private static List<BlockPos> build(Node end) {
		if (end == null) return List.of();
		List<BlockPos> out = new ArrayList<>();
		for (Node n = end; n.parent != null; n = n.parent) out.add(new BlockPos(n.x, n.y, n.z));
		Collections.reverse(out);
		return out;
	}

	private void expand(Node n) {
		int x = n.x, y = n.y, z = n.z;
		for (int[] d : DIRS) {
			int nx = x + d[0], nz = z + d[1];

			// 1) geradeaus
			double feet = clear(nx, y, nz);
			double head = clear(nx, y + 1, nz);
			if (feet >= 0 && head >= 0 && canStand(nx, y - 1, nz)) {
				add(n, nx, y, nz, WALK + feet + head);
			}

			// 2) eine Stufe hoch (Platz über dem eigenen Kopf nötig)
			double above = clear(x, y + 2, z);
			if (above >= 0 && canStand(nx, y, nz)) {
				double f2 = clear(nx, y + 1, nz);
				double h2 = clear(nx, y + 2, nz);
				if (f2 >= 0 && h2 >= 0) add(n, nx, y + 1, nz, WALK * 2 + above + f2 + h2);
			}

			// 3) runter: erst in die Nachbarspalte treten
			if (feet >= 0 && head >= 0) {
				double low = clear(nx, y - 1, nz);
				if (low >= 0 && canStand(nx, y - 2, nz)) {
					add(n, nx, y - 1, nz, WALK * 1.5 + feet + head + low);
				} else if (low == 0) {
					// freier Fall um 2-3 Blöcke, nichts abbauen
					for (int k = 2; k <= 3; k++) {
						if (!WorldUtil.passable(level, new BlockPos(nx, y - k, nz))) break;
						if (canStand(nx, y - k - 1, nz)) {
							add(n, nx, y - k, nz, WALK * (1 + k * 0.5) + feet + head);
							break;
						}
					}
				}
			}
		}

		// 4) senkrecht runtergraben
		BlockPos below = new BlockPos(x, y - 1, z);
		if (!WorldUtil.passable(level, below)) {
			double c = clear(x, y - 1, z);
			if (c > 0 && canStand(x, y - 2, z)) add(n, x, y - 1, z, WALK + c);
		}
	}

	private boolean canStand(int x, int y, int z) {
		return WorldUtil.canStandOn(level, new BlockPos(x, y, z));
	}

	/** 0 = frei, >0 = Abbauzeit, -1 = geht nicht. */
	private double clear(int x, int y, int z) {
		long key = BlockPos.asLong(x, y, z);
		Double c = breakCache.get(key);
		if (c != null) return c;
		BlockPos p = new BlockPos(x, y, z);
		double v;
		if (y < level.getMinY() || y >= level.getMaxY()) v = -1;
		else if (WorldUtil.passable(level, p)) v = 0;
		else if (!WorldUtil.canBreak(level, p)) v = -1;
		else {
			double t = WorldUtil.breakTicks(player, level, p);
			v = t > 400 ? -1 : t + 2; // nichts, was ewig dauert (Obsidian mit der Hand)
		}
		breakCache.put(key, (Double) v);
		return v;
	}

	private void add(Node from, int x, int y, int z, double cost) {
		long key = BlockPos.asLong(x, y, z);
		Node n = nodes.get(key);
		double g = from.g + cost;
		if (n == null) {
			n = new Node(x, y, z);
			n.h = goal.heuristic(x, y, z);
			nodes.put(key, n);
		} else if (n.closed || g >= n.g) {
			return;
		}
		n.g = g;
		n.parent = from;
		n.f = g + n.h * 1.4; // leicht gierig: schneller, kaum schlechtere Wege
		open.add(new Entry(n, n.f));
	}

	public static double walkCost() {
		return WALK;
	}
}

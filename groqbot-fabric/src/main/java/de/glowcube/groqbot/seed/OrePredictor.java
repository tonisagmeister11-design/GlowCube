package de.glowcube.groqbot.seed;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.heightproviders.TrapezoidHeight;
import net.minecraft.world.level.levelgen.heightproviders.UniformHeight;

import java.util.ArrayList;
import java.util.List;

/**
 * Sagt aus dem Seed voraus, wo in einem Chunk Diamanterz liegt (Overworld, Minecraft 26.4, Vanilla-Generator).
 *
 * Minecraft würfelt jedes Erz-Feature mit einem eigenen Zufall, der nur vom Seed, der Chunk-Position und der
 * Nummer des Features abhängt. Der erste Erz-Klumpen jedes Features ist damit exakt berechenbar; spätere Klumpen
 * hängen davon ab, wie viel Stein um den ersten herum lag, und werden deshalb nicht vorhergesagt.
 * Der Klumpen liegt höchstens etwa 3 Blöcke um die Position herum - wenn dort Stein/Tiefenschiefer ist (keine Höhle).
 */
public final class OrePredictor {
	private OrePredictor() {}

	/** Ein vorhergesagter Erz-Klumpen. */
	public record Spot(BlockPos pos, String feature) {}

	private record OreFeature(String name, int index, int count, int rarity, HeightProvider height) {}

	private static final int STEP = GenerationStep.Decoration.UNDERGROUND_ORES.ordinal();

	/**
	 * Nummer des Features in der Reihenfolge, in der der 26.4-Generator die Erze setzt (FeatureSorter, Schritt
	 * UNDERGROUND_ORES). Werden vom Spieltest gegen den echten Generator geprüft.
	 */
	static int IDX_SMALL = 39, IDX_MEDIUM = 40, IDX_LARGE = 41, IDX_BURIED = 42;

	private static List<OreFeature> diamondFeatures() {
		HeightProvider trapezoid = TrapezoidHeight.of(VerticalAnchor.aboveBottom(-80), VerticalAnchor.aboveBottom(80));
		HeightProvider deep = UniformHeight.of(VerticalAnchor.absolute(-64), VerticalAnchor.absolute(-4));
		return List.of(
				new OreFeature("ore_diamond", IDX_SMALL, 7, 0, trapezoid),
				new OreFeature("ore_diamond_medium", IDX_MEDIUM, 2, 0, deep),
				new OreFeature("ore_diamond_large", IDX_LARGE, 1, 9, trapezoid),
				new OreFeature("ore_diamond_buried", IDX_BURIED, 4, 0, trapezoid));
	}

	/** Exakt vorhersagbare Diamant-Klumpen in Chunk (cx, cz) für eine Overworld mit Boden minY und Höhe height. */
	public static List<Spot> diamonds(long seed, int cx, int cz, int minY, int height) {
		List<Spot> out = new ArrayList<>(4);
		WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(0L));
		int x0 = cx << 4, z0 = cz << 4;
		long decorationSeed = random.setDecorationSeed(seed, x0, z0);
		VerticalAnchor.Context ctx = new VerticalAnchor.Context(minY, height, 63);
		for (OreFeature f : diamondFeatures()) {
			random.setFeatureSeed(decorationSeed, f.index(), STEP);
			if (f.rarity() > 0 && !(random.nextFloat() < 1.0F / f.rarity())) continue;
			int x = random.nextInt(16) + x0;
			int z = random.nextInt(16) + z0;
			int y = f.height().sample(random, ctx);
			if (y < minY + 1 || y > minY + height - 1) continue; // unter dem Grundgestein: nichts gesetzt
			out.add(new Spot(new BlockPos(x, y, z), f.name()));
		}
		return out;
	}

	/** Für den Spieltest: Feature-Nummern setzen, die der echte Generator meldet. */
	public static void setIndices(int small, int medium, int large, int buried) {
		IDX_SMALL = small;
		IDX_MEDIUM = medium;
		IDX_LARGE = large;
		IDX_BURIED = buried;
	}
}

package kaptainwutax.seedcrackerX.cracker.storage;

import kaptainwutax.seedcrackerX.SeedCracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.LongStream;

/**
 * 26.4 port: finds the upper 16 bits of the world seed by comparing the biomes the client received with
 * Minecraft's own (vanilla) overworld biome generator.
 *
 * 26.4 no longer sends the hashed seed, and the old seedfinding biome library only knows the biomes up to
 * 1.18-ish (no cherry grove, pale garden, dappled forest, ice caves, sulfur caves ...). Using the game's own
 * noise router and parameter list makes the comparison exact for every biome the game has.
 */
public final class VanillaBiomeSearch {

    /**
     * A biome seen by the client at a block position. Since 26.x chunks store biomes per block: the server
     * "zooms" the 4x4x4 noise biomes with BiomeManager and the obfuscated world seed before sending them.
     */
    public record Point(int x, int y, int z, ResourceKey<Biome> biome) {}

    private static final int MAX_POINTS = 50_000;
    private final Map<Long, Point> points = new ConcurrentHashMap<>();

    private static volatile boolean initialized;
    private static NoiseGeneratorSettings settings;
    private static HolderGetter<NormalNoise> noises;
    private static MultiNoiseBiomeSource source;

    public void add(int x, int y, int z, ResourceKey<Biome> biome) {
        if (points.size() >= MAX_POINTS) return;
        // the client answers THE_VOID for chunks it has not loaded
        if (biome == net.minecraft.world.level.biome.Biomes.THE_VOID) return;
        points.putIfAbsent(BlockPos.asLong(x, y, z), new Point(x, y, z, biome));
    }

    public int size() {
        return points.size();
    }

    public int biomeKinds() {
        return (int) points.values().stream().map(Point::biome).distinct().count();
    }

    private static synchronized void init() {
        if (initialized) return;
        HolderLookup.Provider lookup = VanillaRegistries.createWorldLookup();
        settings = lookup.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
        noises = lookup.lookupOrThrow(Registries.NOISE);
        source = MultiNoiseBiomeSource.createFromPreset(lookup.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
        initialized = true;
    }

    /**
     * A small set of test points: rare biomes first (they reject wrong seeds fastest), spread over many biome
     * kinds and far apart from each other.
     */
    public List<Point> choose(int max) {
        Map<ResourceKey<Biome>, List<Point>> byBiome = new HashMap<>();
        for (Point p : points.values()) byBiome.computeIfAbsent(p.biome(), k -> new ArrayList<>()).add(p);
        List<List<Point>> groups = new ArrayList<>(byBiome.values());
        groups.sort(Comparator.comparingInt(List::size));
        List<Point> out = new ArrayList<>();
        for (int round = 0; out.size() < max; round++) {
            boolean any = false;
            for (List<Point> g : groups) {
                if (round < g.size() && out.size() < max) {
                    // spread: take evenly spaced entries of the group
                    out.add(g.get((int) ((long) round * 7919 % g.size())));
                    any = true;
                }
            }
            if (!any) break;
        }
        return out;
    }

    /** Noise biomes (4x4x4 cells) of the vanilla overworld for a seed. */
    public static net.minecraft.world.level.biome.NoiseBiomeResolver noiseResolver(long worldSeed) {
        init();
        return source.createUncachedResolver(RandomState.createForTesting(noises, worldSeed, settings));
    }

    public static boolean matches(long worldSeed, List<Point> test) {
        init();
        RandomState state = RandomState.createForTesting(noises, worldSeed, settings);
        BiomeManager zoom = new BiomeManager(source.createUncachedResolver(state), BiomeManager.obfuscateSeed(worldSeed));
        for (Point p : test) {
            if (!zoom.getBiome(p.x(), p.y(), p.z()).is(p.biome())) return false;
        }
        return true;
    }

    /** World seeds made by Java's Random.nextLong() (worlds created with an empty seed field): 1-2 per structure seed. */
    private static List<Long> randomWorldSeeds(long structureSeed) {
        List<Long> out = new ArrayList<>();
        for (long ws : com.seedfinding.mccore.rand.seed.StructureSeed.toRandomWorldSeeds(structureSeed)) out.add(ws);
        return out;
    }

    /**
     * Searches world seeds for the given structure seeds. First the few "random" world seeds (empty seed field),
     * then, for at most 16 structure seeds, all 65536 upper bits (in parallel).
     */
    public Set<Long> search(Collection<Long> structureSeeds, BooleanSupplier stop) {
        init();
        Set<Long> found = ConcurrentHashMap.newKeySet();
        List<Point> test = choose(24);
        if (test.size() < 6) return found;
        for (long structureSeed : structureSeeds) {
            for (long ws : randomWorldSeeds(structureSeed)) {
                if (matches(ws, test)) found.add(ws);
            }
        }
        if (!found.isEmpty() || structureSeeds.size() > 16) return found;

        long t0 = System.currentTimeMillis();
        AtomicInteger done = new AtomicInteger();
        for (long structureSeed : structureSeeds) {
            LongStream.range(0, 1 << 16).parallel().forEach(upper -> {
                if (stop.getAsBoolean() || found.size() > 4) return;
                long ws = (upper << 48) | structureSeed;
                if (matches(ws, test)) found.add(ws);
                int n = done.incrementAndGet();
                if (n % 16384 == 0) SeedCracker.LOGGER.info("Vanilla biome search: {} / {}", n, structureSeeds.size() * 65536);
            });
            if (stop.getAsBoolean()) break;
        }
        SeedCracker.LOGGER.info("Vanilla biome search for {} structure seed(s) took {} ms, {} result(s)",
                structureSeeds.size(), System.currentTimeMillis() - t0, found.size());
        return found;
    }

    public void clear() {
        points.clear();
    }
}

package de.glowcube.groqbot.test;

import de.glowcube.groqbot.BotConfig;
import de.glowcube.groqbot.seed.OrePredictor;
import de.glowcube.groqbot.seed.SeedManager;
import kaptainwutax.seedcrackerX.SeedCracker;
import kaptainwutax.seedcrackerX.finder.structure.AbandonedCampFinder;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Seed-Funktionen in einer normalen Welt mit festem Seed. */
public class SeedGameTest implements FabricClientGameTest {
	private static final Logger LOG = LoggerFactory.getLogger("groqbot-seedtest");
	private static final long SEED = 4242L;

	@SuppressWarnings("unchecked")
	private static int index(ServerLevel level, String feature, GenerationStep.Decoration step) {
		try {
			ChunkGenerator gen = level.getChunkSource().getGenerator();
			var f = ChunkGenerator.class.getDeclaredField("featuresPerStep");
			f.setAccessible(true);
			List<FeatureSorter.StepFeatureData> steps = ((Supplier<List<FeatureSorter.StepFeatureData>>) f.get(gen)).get();
			PlacedFeature pf = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE)
					.getValue(Identifier.withDefaultNamespace(feature));
			if (pf == null || step.ordinal() >= steps.size()) return -1;
			return steps.get(step.ordinal()).indexMapping().applyAsInt(pf);
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestSingleplayerContext sp = ctx.worldBuilder().adjustSettings(s -> {
			s.setWorldType(s.getNormalPresetList().getFirst());
			s.setSeed(Long.toString(SEED));
			s.setGenerateStructures(true); // der Test-Standard schaltet Strukturen aus
		}).create()) {
			sp.getConnection().waitForChunksRender();
			ctx.waitTicks(20);
			long serverSeed = sp.getServer().computeOnServer(s -> s.overworld().getSeed());
			LOG.info("Welt-Seed {}", serverSeed);

			// 1) Als Host kennt der Bot den Seed sofort
			long known = ctx.computeOnClient(mc -> SeedManager.INSTANCE.seed().orElse(0L));
			LOG.info("Host-Seed: {}", known);
			if (known != serverSeed) throw new AssertionError("Host-Seed nicht erkannt: " + known);

			// 2) Feature-Nummern im echten 26.4-Generator
			String[][] features = {
					{"ore_diamond", "UNDERGROUND_ORES"}, {"ore_diamond_medium", "UNDERGROUND_ORES"},
					{"ore_diamond_large", "UNDERGROUND_ORES"}, {"ore_diamond_buried", "UNDERGROUND_ORES"},
					{"ore_emerald", "UNDERGROUND_ORES"}, {"monster_room", "UNDERGROUND_STRUCTURES"},
					{"monster_room_deep", "UNDERGROUND_STRUCTURES"}, {"desert_well", "SURFACE_STRUCTURES"},
			};
			int[] idx = new int[features.length];
			for (int i = 0; i < features.length; i++) {
				String name = features[i][0];
				GenerationStep.Decoration step = GenerationStep.Decoration.valueOf(features[i][1]);
				idx[i] = sp.getServer().computeOnServer(s -> index(s.overworld(), name, step));
				LOG.info("Feature-Index {} (Schritt {} = {}): {}", name, step, step.ordinal(), idx[i]);
			}
			int warped = sp.getServer().computeOnServer(s -> index(s.getLevel(Level.NETHER), "warped_fungi", GenerationStep.Decoration.VEGETAL_DECORATION));
			int gateway = sp.getServer().computeOnServer(s -> index(s.getLevel(Level.END), "end_gateway_return", GenerationStep.Decoration.SURFACE_STRUCTURES));
			LOG.info("Feature-Index warped_fungi (Nether, VEGETAL_DECORATION={}): {}, end_gateway_return (End, SURFACE_STRUCTURES={}): {}",
					GenerationStep.Decoration.VEGETAL_DECORATION.ordinal(), warped, GenerationStep.Decoration.SURFACE_STRUCTURES.ordinal(), gateway);
			boolean indicesOk = ctx.computeOnClient(mc -> {
				List<OrePredictor.Spot> a = OrePredictor.diamonds(1, 0, 0, -64, 384);
				OrePredictor.setIndices(idx[0], idx[1], idx[2], idx[3]);
				return a.equals(OrePredictor.diamonds(1, 0, 0, -64, 384));
			});
			LOG.info("Eingebaute Diamant-Feature-Nummern stimmen: {}", indicesOk);
			if (!indicesOk) throw new AssertionError("Diamant-Feature-Nummern in OrePredictor veraltet: " + java.util.Arrays.toString(idx));

			// 3) Vorhersage gegen die echte Welt
			int[] stats = sp.getServer().computeOnServer(s -> {
				ServerLevel lv = s.overworld();
				int predicted = 0, hit = 0, ctrl = 0, ctrlHit = 0;
				for (int cx = -6; cx <= 6; cx++) {
					for (int cz = -6; cz <= 6; cz++) {
						lv.getChunk(cx, cz);
						for (OrePredictor.Spot spot : OrePredictor.diamonds(lv.getSeed(), cx, cz, lv.getMinY(), lv.getHeight())) {
							predicted++;
							if (diamondNear(lv, spot.pos())) hit++;
							ctrl++;
							if (diamondNear(lv, spot.pos().offset(7, 0, -5))) ctrlHit++;
						}
					}
				}
				return new int[] {predicted, hit, ctrl, ctrlHit};
			});
			LOG.info("Diamant-Vorhersage: {} Stellen, {} mit Diamanterz (±3), Gegenprobe {} von {}", stats[0], stats[1], stats[3], stats[2]);
			if (stats[1] < stats[0] * 0.5) throw new AssertionError("Vorhersage zu ungenau: " + stats[1] + "/" + stats[0]);
			if (stats[3] * 2.5 > stats[1]) throw new AssertionError("Gegenprobe zu gut - Test sagt nichts aus");

			// 4) Neue Struktur: verlassenes Lager finden
			BlockPos p = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().blockPosition());
			ChunkPos campChunk = new ChunkPos((p.getX() >> 4) + 3, (p.getZ() >> 4) + 2);
			sp.getServer().runCommand("place structure minecraft:abandoned_camp_forest " + (campChunk.getMinBlockX() + 3) + " "
					+ p.getY() + " " + (campChunk.getMinBlockZ() + 3));
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(40);
			List<BlockPos> found = ctx.computeOnClient(mc -> {
				List<BlockPos> all = new ArrayList<>();
				for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
					ChunkPos c = new ChunkPos(campChunk.x() + dx, campChunk.z() + dz);
					all.addAll(new AbandonedCampFinder(mc.level, c).findInChunk());
				}
				return all;
			});
			LOG.info("Lager-Finder: {} (erwartet Ecke {} {})", found, campChunk.getMinBlockX(), campChunk.getMinBlockZ());
			if (found.stream().noneMatch(b -> b.getX() == campChunk.getMinBlockX() && b.getZ() == campChunk.getMinBlockZ())) {
				throw new AssertionError("Verlassenes Lager nicht erkannt");
			}

			// 4b) Exakter Biom-Vergleich mit dem Vanilla-Generator
			long[] bio = ctx.computeOnClient(mc -> {
				var vs = new kaptainwutax.seedcrackerX.cracker.storage.VanillaBiomeSearch();
				BlockPos c = mc.player.blockPosition();
				for (int dx = -96; dx <= 96; dx += 5) for (int dz = -96; dz <= 96; dz += 7) {
					int bx = c.getX() + dx, bz = c.getZ() + dz;
					mc.level.getBiome(bx, 64, bz).unwrapKey().ifPresent(k -> vs.add(bx, 64, bz, k));
				}
				var test = vs.choose(24);
				long t1 = System.nanoTime();
				boolean right = kaptainwutax.seedcrackerX.cracker.storage.VanillaBiomeSearch.matches(serverSeed, test);
				int wrongOk = 0;
				for (int i = 1; i <= 200; i++) if (kaptainwutax.seedcrackerX.cracker.storage.VanillaBiomeSearch.matches(serverSeed + ((long) i << 48), test)) wrongOk++;
				long us = (System.nanoTime() - t1) / 201 / 1000;
				return new long[] {right ? 1 : 0, wrongOk, us, vs.size(), vs.biomeKinds()};
			});
			LOG.info("Vanilla-Biome: richtiger Seed passt={}, falsche passend={}/200, {} us pro Seed, {} Punkte, {} Biomarten",
					bio[0], bio[1], bio[2], bio[3], bio[4]);
			if (bio[0] != 1 || bio[1] > 0) throw new AssertionError("Vanilla-Biomvergleich falsch");

			// 5) Ohne Host-Zugriff: SeedCrackerX knackt den Seed beim Herumreisen
			ctx.runOnClient(mc -> {
				BotConfig.get().seedFromHost = false;
				SeedManager.INSTANCE.forget();
				SeedCracker.get().reset();
				mc.options.renderDistance().set(10);
			});
			sp.getServer().runCommand("gamemode spectator @a");
			// 5a) Jede Strukturart: natuerliches Vorkommen suchen (locate), hinreisen, Finder pruefen
			{
				// {Struktur, Finder-Typ, Pflicht?}
				String[][] kinds = {{"desert_pyramid", "DESERT_TEMPLE", "1"}, {"jungle_pyramid", "JUNGLE_TEMPLE", "1"},
						{"swamp_hut", "SWAMP_HUT", "1"}, {"igloo", "IGLOO", "1"}, {"shipwreck", "SHIPWRECK", "1"},
						{"shipwreck_beached", "SHIPWRECK", "0"}, {"buried_treasure", "BURIED_TREASURE", "1"},
						{"monument", "MONUMENT", "1"}, {"pillager_outpost", "PILLAGER_OUTPOST", "1"}, {"trial_chambers", "TRIAL_CHAMBERS", "0"}};
				List<String> summary = new ArrayList<>();
				List<String> results = new ArrayList<>();
				for (String[] kind : kinds) {
					String name = kind[0];
					BlockPos at = sp.getServer().computeOnServer(s -> {
						ServerLevel lv = s.overworld();
						var reg = lv.registryAccess().lookupOrThrow(Registries.STRUCTURE);
						var h = reg.getOrThrow(net.minecraft.resources.ResourceKey.create(Registries.STRUCTURE, Identifier.withDefaultNamespace(name)));
						var r = lv.getChunkSource().getGenerator().findNearestMapStructure(lv, net.minecraft.core.HolderSet.direct(h), BlockPos.ZERO, 100, false);
						return r == null ? null : r.getFirst();
					});
					if (at == null) { summary.add(name + " -> nicht in der Welt"); results.add(""); continue; }
					int bx = at.getX(), bz = at.getZ(), cx = bx >> 4, cz = bz >> 4;
					sp.getServer().runCommand("tp @a " + bx + " 150 " + bz);
					ctx.waitTicks(10);
					ctx.waitFor(mc -> {
						if (Math.abs(mc.player.getBlockX() - bx) > 4) return false;
						for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++)
							if (!mc.level.hasChunk(cx + dx, cz + dz)) return false;
						return true;
					}, 20 * 180);
					ctx.waitTicks(40);
					String r = ctx.computeOnClient(mc -> {
						StringBuilder sb = new StringBuilder();
						sb.append("@").append(cx).append(',').append(cz).append(" [").append(mc.level.getBiome(new BlockPos(bx + 8, 64, bz + 8)).getRegisteredName()).append("] ");
						for (var type : kaptainwutax.seedcrackerX.finder.Finder.Type.getForCategory(kaptainwutax.seedcrackerX.finder.Finder.Category.STRUCTURES)) {
							for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
								for (var fi : type.finderBuilder.build(mc.level, new ChunkPos(cx + dx, cz + dz))) {
									var res = fi.findInChunk();
									if (!res.isEmpty()) sb.append(type.name()).append('@').append(dx).append(',').append(dz).append(' ');
								}
							}
						}
						return sb.toString();
					});
					summary.add(name + " -> " + r);
					results.add(r);
				}
				LOG.info("Struktur-Finder einzeln: {}", String.join(" | ", summary));
				ctx.waitTicks(40);
				String stored = ctx.computeOnClient(mc -> {
					StringBuilder sb = new StringBuilder();
					for (var e : SeedCracker.get().getDataStorage().baseSeedData)
						sb.append(e.data.feature.getName()).append('@').append(e.data.chunkX).append(',').append(e.data.chunkZ).append(' ');
					return sb.toString();
				});
				LOG.info("Gespeicherte Strukturdaten: {}", stored);
				// Ein Treffer zaehlt, wenn der Finder anschlaegt oder die Daten schon beim Laden gespeichert wurden
				List<String> missing = new ArrayList<>();
				for (int k = 0; k < kinds.length; k++) {
					boolean ok = results.get(k).contains(kinds[k][1] + "@") || stored.contains(kinds[k][0] + "@");
					if (!ok && kinds[k][2].equals("1")) missing.add(kinds[k][0]);
				}
				if (!missing.isEmpty()) throw new AssertionError("Struktur-Finder erkennen nicht: " + missing);
			}
			long t0 = System.currentTimeMillis();
			long cracked = 0;
			for (int i = 0; i < 60 && cracked == 0; i++) {
				int x = 400 + i * 352, z = (i % 2) * 352;
				sp.getServer().runCommand("tp @a " + x + " 100 " + z);
				ctx.waitTicks(10);
				ctx.waitFor(mc -> {
					int pcx = mc.player.getBlockX() >> 4, pcz = mc.player.getBlockZ() >> 4;
					if (Math.abs(mc.player.getBlockX() - x) > 4) return false;
					for (int dx = -7; dx <= 7; dx++) for (int dz = -7; dz <= 7; dz++) {
						if (!mc.level.hasChunk(pcx + dx, pcz + dz)) return false;
					}
					return true;
				}, 20 * 180);
				ctx.waitTicks(20);
				int n = i;
				cracked = ctx.computeOnClient(mc -> {
					if (n % 3 == 0) LOG.info("Reise {}: {}", n, SeedManager.progress());
					return SeedManager.INSTANCE.seed().orElse(0L);
				});
			}
			// Das Knacken läuft im Hintergrund - kurz warten
			for (int w = 0; w < 60 && cracked == 0; w++) {
				ctx.waitTicks(100);
				cracked = ctx.computeOnClient(mc -> SeedManager.INSTANCE.seed().orElse(0L));
			}
			LOG.info("Geknackt: {} nach {} s ({})", cracked, (System.currentTimeMillis() - t0) / 1000,
					ctx.computeOnClient(mc -> SeedManager.progress()));
			ctx.runOnClient(mc -> BotConfig.get().seedFromHost = true);
			if (cracked != serverSeed) throw new AssertionError("Seed nicht geknackt: " + cracked);
		}
	}

	private static boolean diamondNear(ServerLevel lv, BlockPos c) {
		for (BlockPos b : BlockPos.betweenClosed(c.offset(-3, -3, -3), c.offset(3, 3, 3))) {
			BlockState s = lv.getBlockState(b);
			if (s.is(Blocks.DIAMOND_ORE) || s.is(Blocks.DEEPSLATE_DIAMOND_ORE)) return true;
		}
		return false;
	}
}

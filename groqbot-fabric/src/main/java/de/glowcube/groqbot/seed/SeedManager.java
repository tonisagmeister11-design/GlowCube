package de.glowcube.groqbot.seed;

import de.glowcube.groqbot.BotConfig;
import de.glowcube.groqbot.ChatLog;
import kaptainwutax.seedcrackerX.SeedCracker;
import kaptainwutax.seedcrackerX.cracker.storage.DataStorage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;

import java.util.OptionalLong;

/**
 * Kennt den Seed der aktuellen Welt.
 * Quellen: 1) du bist selbst Host (Einzelspieler oder per Essential/LAN geöffnet) - dann liest der Bot ihn direkt;
 * 2) SeedCrackerX knackt ihn aus Strukturen, Dungeons und Biomen, während der Bot herumläuft;
 * 3) schon einmal gefunden - gespeichert in groqbot.json pro Welt/Server.
 */
public final class SeedManager {
	public static final SeedManager INSTANCE = new SeedManager();

	private String worldKey;
	private Long seed;
	private String source;

	private SeedManager() {}

	public synchronized OptionalLong seed() {
		return seed == null ? OptionalLong.empty() : OptionalLong.of(seed);
	}

	public synchronized String source() {
		return source;
	}

	/** Jeden Client-Tick: Weltwechsel erkennen, gespeicherten Seed laden, als Host direkt auslesen. */
	public void tick(Minecraft mc) {
		String key = mc.level == null ? null : worldKey(mc);
		synchronized (this) {
			if (key == null) {
				worldKey = null;
				seed = null;
				source = null;
				return;
			}
			if (!key.equals(worldKey)) {
				worldKey = key;
				seed = BotConfig.get().seeds.get(key);
				source = seed == null ? null : "gespeichert";
			}
			if (seed != null) return;
		}
		IntegratedServer server = mc.getSingleplayerServer();
		if (server != null && BotConfig.get().seedFromHost) {
			found(server.overworld().getSeed(), "du bist Host - direkt aus der Welt gelesen");
		}
	}

	/** Neuer Seed (vom Host, von SeedCrackerX oder vom Spieler). */
	public void found(long newSeed, String how) {
		synchronized (this) {
			if (worldKey == null) return;
			if (seed != null && seed == newSeed) return;
			seed = newSeed;
			source = how;
			BotConfig.get().seeds.put(worldKey, newSeed);
		}
		BotConfig.get().save();
		ChatLog.bot("Seed dieser Welt: " + newSeed + " (" + how + ")");
	}

	/** Vergessen, z.B. wenn er falsch war. */
	public void forget() {
		synchronized (this) {
			if (worldKey != null) BotConfig.get().seeds.remove(worldKey);
			seed = null;
			source = null;
		}
		BotConfig.get().save();
	}

	/** Kurzer Fortschritt von SeedCrackerX, z.B. "Strukturen 3, 26/40 Bit". */
	public static String progress() {
		try {
			DataStorage ds = SeedCracker.get().getDataStorage();
			int structures = ds.baseSeedData.size();
			int seeds = ds.getTimeMachine().structureSeeds.size();
			String s = "Hinweise " + structures + ", " + Math.round(ds.getBaseBits()) + "/" + Math.round(ds.getWantedBits()) + " Bit";
			if (seeds > 0) s += ", " + seeds + " Struktur-Seed" + (seeds == 1 ? "" : "s") + " - jetzt fehlen noch Biome/Dungeons";
			return s;
		} catch (Throwable t) {
			return "SeedCrackerX nicht bereit";
		}
	}

	private static String worldKey(Minecraft mc) {
		IntegratedServer server = mc.getSingleplayerServer();
		if (server != null) return "welt:" + server.getWorldData().getLevelName();
		ServerData data = mc.getCurrentServer();
		if (data != null) return "server:" + data.ip;
		return "unbekannt";
	}
}

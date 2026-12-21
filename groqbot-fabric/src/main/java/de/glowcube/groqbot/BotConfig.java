package de.glowcube.groqbot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Einstellungen, gespeichert in .minecraft/config/groqbot.json. */
public final class BotConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("groqbot.json");
	private static BotConfig instance;

	/** Groq-API-Key (beginnt mit "gsk_", von console.groq.com/keys). */
	public String apiKey = "";
	/** Modellname (z.B. "openai/gpt-oss-120b") oder "auto" = bestes verfuegbares aus /models. */
	public String model = "auto";
	/** API-Basisadresse, OpenAI-kompatibel. */
	public String baseUrl = "https://api.groq.com/openai/v1";
	/** Suchradius in Chunks für Blöcke. 0 = automatisch (Sichtweite, höchstens 12 Chunks). */
	public int scanChunks = 0;
	/** Bei vollem Inventar wertlose Blöcke (Erde, Stein, Kies ...) wegwerfen, um Erze aufzusammeln. */
	public boolean dropJunk = true;
	/** Bist du selbst Host (Einzelspieler, Essential, LAN), liest der Bot den Seed direkt aus der Welt. */
	public boolean seedFromHost = true;
	/** Gefundene Seeds pro Welt/Server. */
	public java.util.Map<String, Long> seeds = new java.util.HashMap<>();
	/** Version der Datei, damit alte Standardwerte angepasst werden können. */
	public int configVersion = 2;
	/** Bei so wenig Herzen (halbe Herzen) haelt der Bot an. */
	public int minHealth = 8;
	/** KI-Antworten auch im Chat anzeigen (nur für dich sichtbar). */
	public boolean echoToChat = true;

	public static BotConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	private static BotConfig load() {
		try {
			if (Files.exists(FILE)) {
				BotConfig c = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), BotConfig.class);
				if (c != null) {
					if (c.model == null || c.model.isBlank()) c.model = "auto";
					if (c.baseUrl == null || c.baseUrl.isBlank()) c.baseUrl = "https://api.groq.com/openai/v1";
					if (c.apiKey == null) c.apiKey = "";
					if (c.configVersion < 2) {
						c.scanChunks = 0; // früher fest 4 Chunks, jetzt die ganze Sichtweite
						c.dropJunk = true;
						c.configVersion = 2;
					}
					c.scanChunks = Math.max(0, Math.min(16, c.scanChunks));
					if (c.seeds == null) c.seeds = new java.util.HashMap<>();
					return c;
				}
			}
		} catch (Exception e) {
			GroqBotClient.LOG.warn("groqbot.json konnte nicht gelesen werden", e);
		}
		return new BotConfig();
	}

	public void save() {
		try {
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			GroqBotClient.LOG.warn("groqbot.json konnte nicht gespeichert werden", e);
		}
	}

	public boolean hasKey() {
		return apiKey != null && !apiKey.isBlank();
	}

	/** Zeigt nur die letzten 4 Zeichen. */
	public String maskedKey() {
		if (!hasKey()) return "(keiner)";
		String k = apiKey.trim();
		return "••••••" + (k.length() > 4 ? k.substring(k.length() - 4) : "");
	}
}

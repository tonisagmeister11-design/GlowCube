package de.glowcube.groqbot.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.glowcube.groqbot.BotConfig;
import de.glowcube.groqbot.ChatLog;
import de.glowcube.groqbot.bot.BlockScan;
import de.glowcube.groqbot.bot.Bot;
import de.glowcube.groqbot.bot.Task;
import de.glowcube.groqbot.bot.TaskFactory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Uebersetzt deine Sätze mit Groq in Aufträge für den Bot. */
public final class Assistant {
	private static final int MAX_HISTORY = 12;
	private static final List<JsonObject> HISTORY = new ArrayList<>();
	private static volatile boolean busy;

	private static final String SYSTEM = """
			Du bist GroqBot, ein Helfer-Bot in Minecraft (Java Edition 26.4). Du steuerst den Spieler selbst: \
			du kannst laufen, graben, Blöcke abbauen, Drops aufsammeln, Items craften und Tiere für Essen jagen. \
			Automatisch (ohne Auftrag): Wirst du angegriffen, wehrst du dich mit dem besten Schwert oder Werkzeug. \
			Bei Hunger isst du; hast du nichts zu essen, jagst du kurz Tiere und machst dann weiter. \
			Du kannst NICHT schmelzen (Ofen benutzen), bauen/Blöcke setzen, gezielt Monster jagen, handeln oder Truhen benutzen. \
			Der Spieler schreibt dir auf Deutsch (oder einer anderen Sprache) - antworte in seiner Sprache, kurz und freundlich.

			Antworte IMMER nur mit einem JSON-Objekt, ohne Text davor oder danach:
			{
			  "reply": "kurze Antwort an den Spieler (1-2 Sätze)",
			  "replace": true,
			  "tasks": [ ... ]
			}
			"replace": true = laufende Aufträge abbrechen und durch die neuen ersetzen; false = hinten anhängen.

			Mögliche Aufträge:
			1) Abbauen: {"type":"mine","label":"32 Holz","blocks":["#minecraft:logs"],"item":null,"count":32,"y":null}
			   - "blocks": Block-IDs ("minecraft:iron_ore") oder Block-Tags mit # ("#minecraft:logs").
			     Tiefenschiefer-Erze werden automatisch mitgenommen.
			   - "item": Item-ID, die gezählt wird (z.B. "minecraft:diamond" bei Diamanterz, "minecraft:raw_iron" bei Eisenerz,
			     "minecraft:cobblestone" bei Stein). null = abgebaute Blöcke zählen (gut für Holz).
			   - "count": wie viele (Standard: Holz 32, Stein 64, Kohle 32, Eisen 16, Gold 8, Diamanten 5, sonst 16).
			   - Der Bot sieht alle Erze in den geladenen Chunks (Sichtweite) und gräbt direkt hin, auch tief nach unten.
			     Ist das Inventar voll, wirft er wertlosen Kram (Erde, Kies, Stein ...) weg.
			   - "y": Höhe, auf der gegraben wird, wenn nichts in Sicht ist (Diamant/Redstone -58, Gold -16, Lapis 0,
			     Eisen 16, Kohle 45, Kupfer 48, Smaragd 100 (Berge), antiker Schutt 15 im Nether). null für Holz/Oberflaeche.
			   Nuetzliche Tags: #minecraft:logs (alles Holz), #minecraft:oak_logs, #minecraft:birch_logs, #minecraft:spruce_logs,
			   #minecraft:coal_ores, #minecraft:iron_ores, #minecraft:copper_ores, #minecraft:gold_ores, #minecraft:diamond_ores,
			   #minecraft:redstone_ores, #minecraft:lapis_ores, #minecraft:emerald_ores, #minecraft:dirt, #minecraft:sand.
			2) Hingehen: {"type":"goto","label":"zum Haus","x":100,"y":64,"z":-20}
			3) Craften: {"type":"craft","item":"minecraft:stone_pickaxe","count":1}
			   - Der Bot craftet ueber das Rezeptbuch, stellt bei Bedarf selbst eine Werkbank auf und baut sie danach wieder ab.
			   - Fehlende Zwischenprodukte (Bretter, Stöcke, Werkbank) craftet er selbst, Holz und Bruchstein farmt er selbst.
			     Du musst also NICHT jeden Zwischenschritt einzeln angeben.
			   - Geht nur, wenn die Zutaten beschaffbar sind: Eisen-/Goldbarren muss man schmelzen, das kann der Bot nicht.
			   - Ist seine Spitzhacke beim Abbauen kaputt oder zu schwach, craftet er automatisch eine neue.
			4) Essen besorgen (Kühe, Schweine, Schafe, Hühner jagen): {"type":"food","count":6}
			5) Seed der Welt herausfinden: {"type":"seed","minutes":30}
			   - Der Bot läuft herum, bis der eingebaute SeedCrackerX genug Strukturen (Tempel, Hütten, Iglus, Schiffswracks,
			     Außenposten, Trial Chambers, verlassene Lager ...), Dungeons und Biome gesehen hat, und knackt so den Seed.
			   - Ist der Spieler selbst Host der Welt, kennt der Bot den Seed sofort.
			   - Nennt der Spieler den Seed selbst ("der Seed ist 123"): {"type":"seed","value":123}
			   - Mit bekanntem Seed weiß der Bot, wo Diamanten liegen (auch außerhalb der Sichtweite) und läuft beim
			     Diamanten-Farmen direkt dorthin. Unten im Spielerzustand stehen dann die nächsten Diamant-Stellen.
			6) Stoppen: {"type":"stop"}

			Regeln:
			- "fahr/farm/hol/sammle mehr Holz" heisst: Holz abbauen. "mehr Diamanten" heisst: Diamanterz abbauen.
			- Mehrere Wünsche = mehrere Aufträge in sinnvoller Reihenfolge.
			- Fehlt für ein Erz das nötige Werkzeug laut Inventar (Eisen braucht Stein-Spitzhacke, Gold/Diamant/Redstone/Smaragd
			  brauchen Eisen-Spitzhacke, antiker Schutt Diamant-Spitzhacke), sag das im reply und plane trotzdem nur was möglich ist.
			- "finde/knack den Seed", "welcher Seed ist das?" (wenn unbekannt) heisst: seed-Auftrag.
			  Ist der Seed schon bekannt, nenne ihn einfach im reply. "Wo sind Diamanten?" beantwortest du mit den
			  Diamant-Stellen aus dem Spielerzustand (falls vorhanden).
			- Fragen ohne Auftrag (z.B. "was hab ich im Inventar?") beantwortest du nur im reply mit "tasks": [] und "replace": false.
			- "crafte/bau mir X" heisst: craft-Auftrag mit der Item-ID von X.
			- Unmögliches (schmelzen, bauen, gezielt Monster jagen) erklaerst du kurz im reply und gibst keine Aufträge dafür.
			""";

	private Assistant() {}

	public static boolean isBusy() {
		return busy;
	}

	public static void clearHistory() {
		HISTORY.clear();
	}

	/** Muss auf dem Client-Thread aufgerufen werden (liest die Welt). */
	public static void send(String text) {
		if (busy) {
			ChatLog.error("Moment, Groq denkt noch über die letzte Nachricht nach.");
			return;
		}
		if (!BotConfig.get().hasKey()) {
			ChatLog.error("Bitte zuerst deinen Groq-API-Key in den Einstellungen eintragen.");
			return;
		}
		ChatLog.user(text);
		JsonObject user = msg("user", "Spielerzustand:\n" + context() + "\n\nNachricht des Spielers:\n" + text);
		List<JsonObject> messages = new ArrayList<>();
		messages.add(msg("system", SYSTEM));
		messages.addAll(HISTORY);
		messages.add(user);
		busy = true;
		GroqApi.chat(messages).whenComplete((answer, err) -> Minecraft.getInstance().execute(() -> {
			busy = false;
			if (err != null) {
				ChatLog.error(GroqApi.describe(err));
				return;
			}
			// Im Verlauf nur die Nachricht ohne den langen Zustand speichern
			HISTORY.add(msg("user", text));
			HISTORY.add(msg("assistant", answer));
			while (HISTORY.size() > MAX_HISTORY) HISTORY.removeFirst();
			handleAnswer(answer);
		}));
	}

	private static JsonObject msg(String role, String content) {
		JsonObject o = new JsonObject();
		o.addProperty("role", role);
		o.addProperty("content", content);
		return o;
	}

	/** Wertet eine Groq-Antwort aus (oeffentlich für den Test im Spiel). */
	public static void handleAnswer(String answer) {
		JsonObject o = extractJson(answer);
		if (o == null) {
			ChatLog.ai(answer.trim());
			return;
		}
		String reply = str(o, "reply");
		if (reply != null && !reply.isBlank()) ChatLog.ai(reply);

		boolean replace = !o.has("replace") || o.get("replace").isJsonNull() || o.get("replace").getAsBoolean();
		List<Task> tasks = new ArrayList<>();
		boolean stop = false;
		JsonArray arr = o.has("tasks") && o.get("tasks").isJsonArray() ? o.getAsJsonArray("tasks") : new JsonArray();
		for (JsonElement e : arr) {
			if (!e.isJsonObject()) continue;
			JsonObject t = e.getAsJsonObject();
			String type = String.valueOf(str(t, "type")).toLowerCase();
			try {
				switch (type) {
					case "mine" -> {
						List<String> blocks = new ArrayList<>();
						JsonElement b = t.get("blocks");
						if (b != null && b.isJsonArray()) b.getAsJsonArray().forEach(x -> blocks.add(x.getAsString()));
						else if (b != null && b.isJsonPrimitive()) blocks.add(b.getAsString());
						int count = t.has("count") && !t.get("count").isJsonNull() ? t.get("count").getAsInt() : 16;
						Integer y = t.has("y") && !t.get("y").isJsonNull() ? t.get("y").getAsInt() : null;
						tasks.add(TaskFactory.mine(str(t, "label"), blocks, str(t, "item"), count, y));
					}
					case "goto" -> {
						BlockPos pos = new BlockPos(t.get("x").getAsInt(), t.get("y").getAsInt(), t.get("z").getAsInt());
						String label = str(t, "label");
						tasks.add(new Task.GoTo(label == null ? "Gehe zu " + pos.toShortString() : label, pos));
					}
					case "craft" -> {
						int count = t.has("count") && !t.get("count").isJsonNull() ? t.get("count").getAsInt() : 1;
						tasks.add(TaskFactory.craft(str(t, "item"), count));
					}
					case "food", "hunt" -> {
						int count = t.has("count") && !t.get("count").isJsonNull() ? t.get("count").getAsInt() : 6;
						tasks.add(new Task.Hunt(Math.clamp(count, 1, 64), false));
					}
					case "seed" -> {
						if (t.has("value") && !t.get("value").isJsonNull()) {
							de.glowcube.groqbot.seed.SeedManager.INSTANCE.found(t.get("value").getAsLong(), "vom Spieler genannt");
						} else {
							int min = t.has("minutes") && !t.get("minutes").isJsonNull() ? t.get("minutes").getAsInt() : 30;
							tasks.add(new Task.Seed(Math.clamp(min, 1, 120)));
						}
					}
					case "stop" -> stop = true;
					default -> ChatLog.error("Unbekannter Auftrag von Groq: " + type);
				}
			} catch (TaskFactory.BadSpec ex) {
				ChatLog.error(ex.getMessage());
			} catch (Exception ex) {
				ChatLog.error("Auftrag nicht verstanden: " + t);
			}
		}
		if (stop && tasks.isEmpty()) {
			Bot.INSTANCE.stop("Gestoppt.");
			return;
		}
		if (!tasks.isEmpty()) Bot.INSTANCE.enqueue(tasks, replace || stop);
	}

	private static String str(JsonObject o, String k) {
		JsonElement e = o.get(k);
		return e == null || e.isJsonNull() ? null : e.getAsString();
	}

	/** Holt das JSON aus der Antwort, auch wenn es in ```json ... ``` steckt. */
	private static JsonObject extractJson(String s) {
		int a = s.indexOf('{');
		int b = s.lastIndexOf('}');
		if (a < 0 || b <= a) return null;
		try {
			return JsonParser.parseString(s.substring(a, b + 1)).getAsJsonObject();
		} catch (Exception e) {
			return null;
		}
	}

	// ------------------------------------------------------------------ Zustand für Groq

	private static String context() {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null) return "(nicht in einer Welt)";
		StringBuilder sb = new StringBuilder();
		BlockPos pos = p.blockPosition();
		sb.append("Position: ").append(pos.getX()).append(' ').append(pos.getY()).append(' ').append(pos.getZ())
				.append(", Dimension: ").append(mc.level.dimension().identifier())
				.append(", Leben: ").append((int) p.getHealth()).append("/20")
				.append(", Hunger: ").append(p.getFoodData().getFoodLevel()).append("/20")
				.append(", Modus: ").append(p.isCreative() ? "Kreativ" : "Überleben").append('\n');

		Map<String, Integer> inv = new TreeMap<>();
		Inventory in = p.getInventory();
		for (int i = 0; i < in.getContainerSize(); i++) {
			ItemStack st = in.getItem(i);
			if (st.isEmpty()) continue;
			inv.merge(BuiltInRegistries.ITEM.getKey(st.getItem()).getPath(), st.getCount(), Integer::sum);
		}
		sb.append("Inventar: ").append(inv.isEmpty() ? "leer" : inv.toString()).append('\n');

		Map<String, Integer> near = nearby(mc, pos);
		sb.append("In der Nähe (Umkreis ~48 Blöcke, Anzahl Blöcke): ").append(near.isEmpty() ? "nichts Besonderes" : near.toString()).append('\n');

		var seed = de.glowcube.groqbot.seed.SeedManager.INSTANCE.seed();
		if (seed.isPresent()) {
			sb.append("Seed der Welt: ").append(seed.getAsLong()).append(" (").append(de.glowcube.groqbot.seed.SeedManager.INSTANCE.source()).append(")\n");
			if (mc.level.dimension() == net.minecraft.world.level.Level.OVERWORLD) {
				sb.append("Nächste Diamant-Stellen laut Seed (x y z): ").append(nearestDiamonds(seed.getAsLong(), mc, pos)).append('\n');
			}
		} else {
			sb.append("Seed der Welt: unbekannt (SeedCrackerX: ").append(de.glowcube.groqbot.seed.SeedManager.progress()).append(")\n");
		}

		List<String> q = Bot.INSTANCE.queuedLabels();
		sb.append("Laufende Aufträge: ").append(q.isEmpty() ? "keine" : String.join("; ", q))
				.append(" | Status: ").append(Bot.INSTANCE.statusLine());
		return sb.toString();
	}

	private static String nearestDiamonds(long seed, Minecraft mc, BlockPos pos) {
		List<BlockPos> all = new ArrayList<>();
		int pcx = pos.getX() >> 4, pcz = pos.getZ() >> 4;
		for (int cx = pcx - 4; cx <= pcx + 4; cx++) {
			for (int cz = pcz - 4; cz <= pcz + 4; cz++) {
				for (var s : de.glowcube.groqbot.seed.OrePredictor.diamonds(seed, cx, cz, mc.level.getMinY(), mc.level.getHeight())) {
					if (s.pos().getY() <= -48) all.add(s.pos());
				}
			}
		}
		all.sort(java.util.Comparator.comparingDouble(b -> b.distSqr(pos)));
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < Math.min(5, all.size()); i++) {
			if (i > 0) sb.append(", ");
			sb.append(all.get(i).toShortString());
		}
		return sb.isEmpty() ? "keine in der Nähe" : sb.toString();
	}

	private static Map<String, Integer> nearby(Minecraft mc, BlockPos pos) {
		Map<String, Integer> out = new LinkedHashMap<>();
		BlockScan.forEach(mc.level, pos, 3, Assistant::interesting, (bp, s) -> out.merge(category(s), 1, Integer::sum));
		return out;
	}

	private static boolean interesting(BlockState s) {
		return s.is(BlockTags.LOGS) || s.is(TaskFactory.COAL_ORES) || s.is(BlockTags.IRON_ORES)
				|| s.is(BlockTags.COPPER_ORES) || s.is(BlockTags.GOLD_ORES) || s.is(TaskFactory.REDSTONE_ORES)
				|| s.is(TaskFactory.LAPIS_ORES) || s.is(TaskFactory.DIAMOND_ORES) || s.is(TaskFactory.EMERALD_ORES)
				|| s.is(Blocks.ANCIENT_DEBRIS) || s.is(Blocks.NETHER_QUARTZ_ORE);
	}

	private static String category(BlockState s) {
		if (s.is(BlockTags.LOGS)) return "holz";
		if (s.is(TaskFactory.COAL_ORES)) return "kohle_erz";
		if (s.is(BlockTags.IRON_ORES)) return "eisen_erz";
		if (s.is(BlockTags.COPPER_ORES)) return "kupfer_erz";
		if (s.is(BlockTags.GOLD_ORES)) return "gold_erz";
		if (s.is(TaskFactory.REDSTONE_ORES)) return "redstone_erz";
		if (s.is(TaskFactory.LAPIS_ORES)) return "lapis_erz";
		if (s.is(TaskFactory.DIAMOND_ORES)) return "diamant_erz";
		if (s.is(TaskFactory.EMERALD_ORES)) return "smaragd_erz";
		if (s.is(Blocks.ANCIENT_DEBRIS)) return "antiker_schutt";
		return "quarz_erz";
	}
}

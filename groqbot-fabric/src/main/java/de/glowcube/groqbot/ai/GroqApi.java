package de.glowcube.groqbot.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.glowcube.groqbot.BotConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Spricht mit der Groq-API (OpenAI-kompatibel, api.groq.com/openai/v1): /v1/models und /v1/chat/completions. */
public final class GroqApi {
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.build();
	private static final String FALLBACK_MODEL = "openai/gpt-oss-120b";
	/** Bevorzugte Groq-Modelle fuer "auto", bestes zuerst (gibt es nicht alle in jedem Tarif). */
	private static final List<String> PREFERRED = List.of(
			"openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b", "llama-3.3-70b-versatile",
			"meta-models/muse-spark-open", "minimaxai/minimax-m2.7", "llama-3.1-8b-instant");

	private static volatile String resolvedModel;

	private GroqApi() {}

	public static final class ApiException extends RuntimeException {
		public ApiException(String msg) {
			super(msg);
		}
	}

	/** Das Modell, das wirklich benutzt wird (nach "auto"-Aufloesung). */
	public static String currentModel() {
		String m = BotConfig.get().model;
		if (m == null || m.isBlank() || m.equalsIgnoreCase("auto")) {
			return resolvedModel != null ? resolvedModel : "auto";
		}
		return m.trim();
	}

	public static void resetModelCache() {
		resolvedModel = null;
	}

	private static String base() {
		String b = BotConfig.get().baseUrl.trim();
		return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
	}

	private static HttpRequest.Builder request(String path) {
		return HttpRequest.newBuilder(URI.create(base() + path))
				.timeout(Duration.ofSeconds(90))
				.header("Authorization", "Bearer " + BotConfig.get().apiKey.trim())
				.header("Content-Type", "application/json")
				.header("Accept", "application/json");
	}

	/** Liefert die Liste der Modell-IDs, die der Key benutzen darf. */
	public static CompletableFuture<JsonArray> listModels() {
		if (!BotConfig.get().hasKey()) {
			return CompletableFuture.failedFuture(new ApiException("Kein API-Key eingetragen."));
		}
		return HTTP.sendAsync(request("/models").GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
				.thenApply(r -> {
					check(r);
					JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
					return o.has("data") ? o.getAsJsonArray("data") : new JsonArray();
				});
	}

	/** "auto": das beste Chat-Modell, das dein Key bei Groq nutzen darf. */
	private static CompletableFuture<String> model() {
		String m = currentModel();
		if (!m.equals("auto")) return CompletableFuture.completedFuture(m);
		return listModels().handle((arr, err) -> {
			if (err != null || arr == null) return FALLBACK_MODEL;
			java.util.Set<String> ids = new java.util.LinkedHashSet<>();
			for (JsonElement e : arr) {
				JsonObject o = e.getAsJsonObject();
				if (o.has("active") && !o.get("active").getAsBoolean()) continue;
				if (o.has("id")) ids.add(o.get("id").getAsString());
			}
			String best = null;
			for (String want : PREFERRED) {
				if (ids.contains(want)) {
					best = want;
					break;
				}
			}
			if (best == null) {
				// unbekannte Liste: erstes Modell, das nach Text-Chat aussieht
				for (String id : ids) {
					if (isChatModel(id)) {
						best = id;
						break;
					}
				}
			}
			resolvedModel = best != null ? best : FALLBACK_MODEL;
			return resolvedModel;
		});
	}

	/** Filtert Sprach-, Sprachausgabe- und Schutzmodelle heraus. */
	public static boolean isChatModel(String id) {
		String low = id.toLowerCase(Locale.ROOT);
		return !(low.contains("whisper") || low.contains("tts") || low.contains("orpheus") || low.contains("guard")
				|| low.contains("safeguard") || low.contains("embed") || low.contains("distil") || low.contains("playai")
				|| low.contains("vision") || low.contains("compound"));
	}

	/** Schickt den Verlauf und liefert den Text der Antwort. */
	public static CompletableFuture<String> chat(List<JsonObject> messages) {
		if (!BotConfig.get().hasKey()) {
			return CompletableFuture.failedFuture(new ApiException("Kein API-Key eingetragen. Öffne die Einstellungen."));
		}
		return model().thenCompose(model -> {
			JsonObject body = new JsonObject();
			body.addProperty("model", model);
			body.addProperty("temperature", 0.3);
			body.addProperty("stream", false);
			// GPT-OSS denkt sonst lange nach - fuer kurze Bot-Befehle reicht wenig
			if (model.contains("gpt-oss")) body.addProperty("reasoning_effort", "low");
			JsonArray msgs = new JsonArray();
			messages.forEach(msgs::add);
			body.add("messages", msgs);
			HttpRequest req = request("/chat/completions")
					.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
					.build();
			return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}).thenApply(r -> {
			check(r);
			JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
			JsonArray choices = o.getAsJsonArray("choices");
			if (choices == null || choices.isEmpty()) throw new ApiException("Leere Antwort von Groq.");
			JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
			JsonElement content = msg == null ? null : msg.get("content");
			if (content == null || content.isJsonNull()) throw new ApiException("Groq hat keinen Text geliefert.");
			return content.getAsString();
		});
	}

	private static void check(HttpResponse<String> r) {
		int c = r.statusCode();
		if (c >= 200 && c < 300) return;
		String detail = r.body() == null ? "" : r.body();
		try {
			JsonObject o = JsonParser.parseString(detail).getAsJsonObject();
			if (o.has("error")) {
				JsonElement e = o.get("error");
				detail = e.isJsonObject() && e.getAsJsonObject().has("message")
						? e.getAsJsonObject().get("message").getAsString() : e.toString();
			}
		} catch (Exception ignored) {
		}
		if (detail.length() > 200) detail = detail.substring(0, 200) + "...";
		String msg = switch (c) {
			case 400 -> "Groq hat die Anfrage abgelehnt (400): " + detail;
			case 401, 403 -> "API-Key ungültig oder ohne Berechtigung (" + c + "). " + detail;
			case 404 -> "Modell oder Adresse nicht gefunden (404). Prüfe das Modell in den Einstellungen. " + detail;
			case 429 -> "Zu viele Anfragen oder Guthaben aufgebraucht (429). " + detail;
			default -> "Fehler von Groq (" + c + "): " + detail;
		};
		throw new ApiException(msg);
	}

	/** Packt CompletionException aus, für saubere Fehlermeldungen. */
	public static String describe(Throwable t) {
		while ((t instanceof CompletionException || t.getCause() instanceof ApiException) && t.getCause() != null) {
			t = t.getCause();
		}
		if (t instanceof ApiException) return t.getMessage();
		if (t instanceof java.net.http.HttpTimeoutException) return "Groq antwortet nicht (Zeitüberschreitung).";
		if (t instanceof java.net.ConnectException) return "Keine Verbindung zu " + base() + ".";
		return t.getClass().getSimpleName() + ": " + t.getMessage();
	}
}

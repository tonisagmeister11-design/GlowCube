package de.glowcube.grokbot.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.glowcube.grokbot.BotConfig;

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

/** Spricht mit der xAI-API (OpenAI-kompatibel): /v1/models und /v1/chat/completions. */
public final class GrokApi {
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.build();
	private static final String FALLBACK_MODEL = "grok-4";

	private static volatile String resolvedModel;

	private GrokApi() {}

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

	/** Neuestes Grok-Textmodell; bevorzugt schnelle Varianten, weil der Bot kurze Antworten braucht. */
	private static CompletableFuture<String> model() {
		String m = currentModel();
		if (!m.equals("auto")) return CompletableFuture.completedFuture(m);
		return listModels().handle((arr, err) -> {
			if (err != null || arr == null) return FALLBACK_MODEL;
			String best = null;
			long bestScore = Long.MIN_VALUE;
			for (JsonElement e : arr) {
				JsonObject o = e.getAsJsonObject();
				String id = o.has("id") ? o.get("id").getAsString() : "";
				String low = id.toLowerCase(Locale.ROOT);
				if (!low.startsWith("grok")) continue;
				if (low.contains("image") || low.contains("imagine") || low.contains("vision") || low.contains("video")
						|| low.contains("embed") || low.contains("tts") || low.contains("voice") || low.contains("audio")
						|| low.contains("code")) continue;
				long created = o.has("created") ? o.get("created").getAsLong() : 0;
				long score = created * 10;
				if (low.contains("fast") || low.contains("non-reasoning")) score += 5;
				if (score > bestScore) {
					bestScore = score;
					best = id;
				}
			}
			resolvedModel = best != null ? best : FALLBACK_MODEL;
			return resolvedModel;
		});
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
			if (choices == null || choices.isEmpty()) throw new ApiException("Leere Antwort von Grok.");
			JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
			JsonElement content = msg == null ? null : msg.get("content");
			if (content == null || content.isJsonNull()) throw new ApiException("Grok hat keinen Text geliefert.");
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
			case 400 -> "Grok hat die Anfrage abgelehnt (400): " + detail;
			case 401, 403 -> "API-Key ungültig oder ohne Berechtigung (" + c + "). " + detail;
			case 404 -> "Modell oder Adresse nicht gefunden (404). Prüfe das Modell in den Einstellungen. " + detail;
			case 429 -> "Zu viele Anfragen oder Guthaben aufgebraucht (429). " + detail;
			default -> "Fehler von Grok (" + c + "): " + detail;
		};
		throw new ApiException(msg);
	}

	/** Packt CompletionException aus, für saubere Fehlermeldungen. */
	public static String describe(Throwable t) {
		while ((t instanceof CompletionException || t.getCause() instanceof ApiException) && t.getCause() != null) {
			t = t.getCause();
		}
		if (t instanceof ApiException) return t.getMessage();
		if (t instanceof java.net.http.HttpTimeoutException) return "Grok antwortet nicht (Zeitüberschreitung).";
		if (t instanceof java.net.ConnectException) return "Keine Verbindung zu " + base() + ".";
		return t.getClass().getSimpleName() + ": " + t.getMessage();
	}
}

package de.glowcube.groqbot.gui;

import com.google.gson.JsonElement;
import de.glowcube.groqbot.BotConfig;
import de.glowcube.groqbot.ai.GroqApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** API-Key und Modell eintragen. */
public class SettingsScreen extends Screen {
	private final Screen parent;
	private EditBox keyBox;
	private EditBox modelBox;
	private Button echoButton;
	private boolean echo;
	private String info = "";
	private int infoColor = 0xFFB0B0B0;

	public SettingsScreen(Screen parent) {
		super(Component.literal("GroqBot - Einstellungen"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		BotConfig c = BotConfig.get();
		echo = c.echoToChat;
		int w = Math.min(320, width - 20);
		int x = (width - w) / 2;
		int y = height / 2 - 70;

		keyBox = new EditBox(font, x, y + 12, w, 20, Component.literal("API-Key"));
		keyBox.setMaxLength(300);
		keyBox.setHint(Component.literal(c.hasKey() ? "gespeichert: " + c.maskedKey() + " (leer lassen = behalten)" : "gsk_..."));
		// Key beim Tippen nur als Sternchen zeigen
		keyBox.addFormatter((text, offset) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
		addRenderableWidget(keyBox);

		modelBox = new EditBox(font, x, y + 52, w, 20, Component.literal("Modell"));
		modelBox.setMaxLength(100);
		modelBox.setValue(c.model);
		modelBox.setHint(Component.literal("auto"));
		addRenderableWidget(modelBox);

		echoButton = addRenderableWidget(Button.builder(echoLabel(), b -> {
			echo = !echo;
			b.setMessage(echoLabel());
		}).bounds(x, y + 80, w, 20).build());

		int bw = (w - 8) / 3;
		addRenderableWidget(Button.builder(Component.literal("Key testen"), b -> test()).bounds(x, y + 108, bw, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Speichern"), b -> {
			save();
			onClose();
		}).bounds(x + bw + 4, y + 108, bw, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Abbrechen"), b -> onClose())
				.bounds(x + 2 * (bw + 4), y + 108, w - 2 * (bw + 4), 20).build());

		setInitialFocus(keyBox);
	}

	private Component echoLabel() {
		return Component.literal("Antworten auch im Chat zeigen: " + (echo ? "AN" : "AUS"));
	}

	private void save() {
		BotConfig c = BotConfig.get();
		String k = keyBox.getValue().trim();
		if (!k.isEmpty()) c.apiKey = k;
		String m = modelBox.getValue().trim();
		c.model = m.isEmpty() ? "auto" : m;
		c.echoToChat = echo;
		c.save();
		GroqApi.resetModelCache();
	}

	private void test() {
		save();
		info = "Teste ...";
		infoColor = 0xFFFFD700;
		GroqApi.listModels().whenComplete((arr, err) -> Minecraft.getInstance().execute(() -> {
			if (err != null) {
				info = GroqApi.describe(err);
				infoColor = 0xFFFF6B6B;
				return;
			}
			List<String> ids = new ArrayList<>();
			for (JsonElement e : arr) {
				String id = e.getAsJsonObject().get("id").getAsString();
				if (GroqApi.isChatModel(id)) ids.add(id);
			}
			info = "Key funktioniert! Chat-Modelle: " + (ids.isEmpty() ? "(keine gefunden?)" : String.join(", ", ids));
			infoColor = 0xFF7CFC7C;
		}));
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		int w = Math.min(320, width - 20);
		int x = (width - w) / 2;
		int y = height / 2 - 70;
		g.centeredText(font, title, width / 2, y - 24, 0xFFFFD700);
		g.text(font, "Groq-API-Key (von console.groq.com/keys):", x, y, 0xFFE0E0E0);
		g.text(font, "Modell (\"auto\" = bestes verfügbares Modell):", x, y + 40, 0xFFE0E0E0);
		g.text(font, "Benutzt gerade: " + GroqApi.currentModel(), x, y + 132, 0xFF909090);
		int ly = y + 146;
		for (FormattedCharSequence l : font.split(Component.literal(info), w)) {
			g.text(font, l, x, ly, infoColor);
			ly += font.lineHeight + 1;
		}
		g.text(font, "Der Key wird lokal in config/groqbot.json gespeichert.", x, height - 14, 0xFF707070);
	}
}

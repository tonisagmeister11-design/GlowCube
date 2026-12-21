package de.glowcube.groqbot.gui;

import de.glowcube.groqbot.BotConfig;
import de.glowcube.groqbot.ChatLog;
import de.glowcube.groqbot.ai.Assistant;
import de.glowcube.groqbot.bot.Bot;
import de.glowcube.groqbot.bot.Task;
import de.glowcube.groqbot.bot.TaskFactory;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Das GroqBot-Menü: Verlauf, Eingabe, Schnellknöpfe. */
public class GroqScreen extends Screen {
	private static final int PANEL_BG = 0xC0101018;
	private static final int BORDER = 0xFF6A5ACD;

	private EditBox input;
	private int left, panelW, logTop, logBottom;
	private int scroll;

	public GroqScreen() {
		super(Component.literal("GroqBot"));
	}

	@Override
	protected void init() {
		panelW = Math.min(460, width - 20);
		left = (width - panelW) / 2;
		logTop = 34;
		logBottom = height - 82;

		// Schnellknöpfe: laufen ohne KI, sofort
		int qy = height - 76;
		String[] names = {"Holz", "Stein", "Kohle", "Eisen", "Diamanten", "Spitzhacke", "Essen", "Seed"};
		List<Supplier<Task>> quick = List.of(
				() -> TaskFactory.wood(32), () -> TaskFactory.stone(64), () -> TaskFactory.coal(32),
				() -> TaskFactory.iron(16), () -> TaskFactory.diamonds(5), TaskFactory::bestPickaxe,
				() -> new Task.Hunt(6, false), () -> new Task.Seed(30));
		int qw = (panelW - (names.length - 1) * 4) / names.length;
		for (int i = 0; i < names.length; i++) {
			Supplier<Task> s = quick.get(i);
			addRenderableWidget(Button.builder(Component.literal(names[i]), b -> {
				Task t = s.get();
				ChatLog.user("[Knopf] " + t.label());
				Bot.INSTANCE.enqueue(List.of(t), false);
			}).bounds(left + i * (qw + 4), qy, qw, 20)
					.tooltip(Component.literal("Ohne KI sofort starten (wird hinten angehängt)")).build());
		}

		input = new EditBox(font, left, height - 50, panelW - 64, 20, Component.literal("Nachricht"));
		input.setMaxLength(500);
		input.setHint(Component.literal(BotConfig.get().hasKey()
				? "z.B. \"farm mehr Holz\" oder \"hol mir 5 Diamanten\""
				: "Erst API-Key in den Einstellungen eintragen"));
		addRenderableWidget(input);
		addRenderableWidget(Button.builder(Component.literal("Senden"), b -> send())
				.bounds(left + panelW - 60, height - 50, 60, 20).build());

		int bw = (panelW - 8) / 3;
		addRenderableWidget(Button.builder(Component.literal("Stopp"), b -> Bot.INSTANCE.stop("Gestoppt."))
				.bounds(left, height - 26, bw, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Einstellungen"), b -> minecraft.gui.setScreen(new SettingsScreen(this)))
				.bounds(left + bw + 4, height - 26, bw, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Schließen"), b -> onClose())
				.bounds(left + 2 * (bw + 4), height - 26, panelW - 2 * (bw + 4), 20).build());

		setInitialFocus(input);
	}

	private void send() {
		String text = input.getValue().trim();
		if (text.isEmpty()) return;
		input.setValue("");
		scroll = 0;
		String low = text.toLowerCase();
		if (low.equals("stop") || low.equals("stopp") || low.equals("halt")) {
			ChatLog.user(text);
			Bot.INSTANCE.stop("Gestoppt.");
			return;
		}
		Assistant.send(text);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		if (input != null && input.isFocused() && (e.key() == InputConstants.KEY_RETURN || e.key() == InputConstants.KEY_NUMPADENTER)) {
			send();
			return true;
		}
		return super.keyPressed(e);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		scroll = Math.max(0, scroll + (int) Math.signum(sy) * 2);
		return true;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);

		g.centeredText(font, Component.literal("GroqBot - KI-Helfer"), width / 2, 8, 0xFFFFD700);
		g.centeredText(font, Component.literal(Bot.INSTANCE.statusLine()), width / 2, 20, 0xFFB0B0B0);

		g.fill(left - 2, logTop - 2, left + panelW + 2, logBottom + 2, BORDER);
		g.fill(left - 1, logTop - 1, left + panelW + 1, logBottom + 1, PANEL_BG);

		List<FormattedCharSequence> lines = new ArrayList<>();
		List<Integer> colors = new ArrayList<>();
		for (ChatLog.Entry en : ChatLog.entries()) {
			String prefix;
			int color;
			switch (en.kind()) {
				case USER -> { prefix = "Du: "; color = 0xFFFFFFFF; }
				case AI -> { prefix = "Groq: "; color = 0xFF7FDBFF; }
				case BOT -> { prefix = "Bot: "; color = 0xFF7CFC7C; }
				default -> { prefix = "Fehler: "; color = 0xFFFF6B6B; }
			}
			for (FormattedCharSequence l : font.split(Component.literal(prefix + en.text()), panelW - 8)) {
				lines.add(l);
				colors.add(color);
			}
		}
		if (Assistant.isBusy()) {
			String dots = ".".repeat((int) (System.currentTimeMillis() / 400 % 4));
			lines.add(Component.literal("Groq denkt nach" + dots).getVisualOrderText());
			colors.add(0xFFFFD700);
		}
		if (lines.isEmpty()) {
			String hint = BotConfig.get().hasKey()
					? "Schreib unten, was ich tun soll - z.B. \"fahr mehr Holz\" oder \"hol 5 Diamanten\"."
					: "Willkommen! Trag zuerst unter \"Einstellungen\" deinen Groq-API-Key ein (console.groq.com/keys). Die Knöpfe gehen auch ohne Key.";
			for (FormattedCharSequence l : font.split(Component.literal(hint), panelW - 8)) {
				lines.add(l);
				colors.add(0xFFB0B0B0);
			}
		}

		int lineH = font.lineHeight + 1;
		int visible = Math.max(1, (logBottom - logTop - 4) / lineH);
		int maxScroll = Math.max(0, lines.size() - visible);
		if (scroll > maxScroll) scroll = maxScroll;
		int end = lines.size() - scroll;
		int start = Math.max(0, end - visible);
		int y = logTop + 2;
		for (int i = start; i < end; i++) {
			g.text(font, lines.get(i), left + 4, y, colors.get(i));
			y += lineH;
		}
	}
}

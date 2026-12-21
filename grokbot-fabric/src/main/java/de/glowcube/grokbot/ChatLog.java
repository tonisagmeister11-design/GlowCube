package de.glowcube.grokbot;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Verlauf, den das Menü anzeigt. Wird nur auf dem Client-Thread benutzt. */
public final class ChatLog {
	public enum Kind { USER, AI, BOT, ERROR }

	public record Entry(Kind kind, String text) {}

	private static final List<Entry> ENTRIES = new ArrayList<>();
	private static final int MAX = 80;

	private ChatLog() {}

	public static List<Entry> entries() {
		return ENTRIES;
	}

	public static void add(Kind kind, String text) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			ENTRIES.add(new Entry(kind, text));
			while (ENTRIES.size() > MAX) ENTRIES.removeFirst();
			if (kind != Kind.USER && BotConfig.get().echoToChat && mc.player != null) {
				ChatFormatting color = switch (kind) {
					case AI -> ChatFormatting.AQUA;
					case BOT -> ChatFormatting.GREEN;
					case ERROR -> ChatFormatting.RED;
					default -> ChatFormatting.WHITE;
				};
				mc.player.sendSystemMessage(Component.literal("[GrokBot] ").withStyle(ChatFormatting.GOLD)
						.append(Component.literal(text).withStyle(color)));
			}
		});
	}

	public static void user(String t) { add(Kind.USER, t); }
	public static void ai(String t) { add(Kind.AI, t); }
	public static void bot(String t) { add(Kind.BOT, t); }
	public static void error(String t) { add(Kind.ERROR, t); }

	public static void clear() {
		ENTRIES.clear();
	}
}

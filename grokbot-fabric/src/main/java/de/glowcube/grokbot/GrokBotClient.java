package de.glowcube.grokbot;

import com.mojang.blaze3d.platform.InputConstants;
import de.glowcube.grokbot.bot.Bot;
import de.glowcube.grokbot.gui.GrokScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GrokBotClient implements ClientModInitializer {
	public static final String MOD_ID = "grokbot";
	public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

	private static final KeyMapping.Category CATEGORY =
			KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));

	/** Menü oeffnen: Standard Strg rechts (Strg links ist in Minecraft schon Sprinten). */
	public static KeyMapping menuKey;
	/** Bot sofort anhalten: Standard Ende-Taste. */
	public static KeyMapping stopKey;

	@Override
	public void onInitializeClient() {
		BotConfig.get();
		menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.grokbot.menu",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_RCONTROL, CATEGORY));
		stopKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.grokbot.stop",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_END, CATEGORY));

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (menuKey.consumeClick()) {
				if (mc.player != null && mc.gui.screen() == null) mc.gui.setScreen(new GrokScreen());
			}
			while (stopKey.consumeClick()) {
				Bot.INSTANCE.stop("Gestoppt (Taste).");
			}
			Bot.INSTANCE.tick(mc);
		});
		LOG.info("GrokBot geladen - Menü mit {}", menuKey.getTranslatedKeyMessage().getString());
	}
}

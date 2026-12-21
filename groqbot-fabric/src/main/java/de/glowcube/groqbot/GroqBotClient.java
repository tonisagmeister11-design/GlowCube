package de.glowcube.groqbot;

import com.mojang.blaze3d.platform.InputConstants;
import de.glowcube.groqbot.bot.Bot;
import de.glowcube.groqbot.gui.GroqScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GroqBotClient implements ClientModInitializer {
	public static final String MOD_ID = "groqbot";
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
		menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.groqbot.menu",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_RCONTROL, CATEGORY));
		stopKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.groqbot.stop",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_END, CATEGORY));

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (menuKey.consumeClick()) {
				if (mc.player != null && mc.gui.screen() == null) mc.gui.setScreen(new GroqScreen());
			}
			while (stopKey.consumeClick()) {
				Bot.INSTANCE.stop("Gestoppt (Taste).");
			}
			de.glowcube.groqbot.seed.SeedManager.INSTANCE.tick(mc);
			Bot.INSTANCE.tick(mc);
		});
		LOG.info("GroqBot geladen - Menü mit {}", menuKey.getTranslatedKeyMessage().getString());
	}
}

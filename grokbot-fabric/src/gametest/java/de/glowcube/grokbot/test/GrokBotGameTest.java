package de.glowcube.grokbot.test;

import de.glowcube.grokbot.ai.Assistant;
import de.glowcube.grokbot.bot.Bot;
import de.glowcube.grokbot.bot.TaskFactory;
import de.glowcube.grokbot.gui.GrokScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Startet eine Testwelt und laesst den Bot wirklich Holz und Diamanten abbauen. */
public class GrokBotGameTest implements FabricClientGameTest {
	private static final Logger LOG = LoggerFactory.getLogger("grokbot-test");

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
			sp.getConnection().waitForChunksRender();
			BlockPos base = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().blockPosition());
			int x = base.getX(), y = base.getY(), z = base.getZ();
			LOG.info("Spieler steht bei {}", base);
			String[] cmds = {
					"difficulty peaceful",
					"time set day",
					"gamemode survival @a",
					"clear @a",
					// Testgelaende: fester Boden
					"fill " + (x - 20) + " " + (y - 1) + " " + (z - 20) + " " + (x + 20) + " " + (y - 1) + " " + (z + 20) + " minecraft:stone",
					"fill " + (x - 20) + " " + y + " " + (z - 20) + " " + (x + 20) + " " + (y + 10) + " " + (z + 20) + " minecraft:air",
					// drei Baeume
					"fill " + (x + 5) + " " + y + " " + (z + 3) + " " + (x + 5) + " " + (y + 4) + " " + (z + 3) + " minecraft:oak_log",
					"fill " + (x - 6) + " " + y + " " + (z - 5) + " " + (x - 6) + " " + (y + 4) + " " + (z - 5) + " minecraft:birch_log",
					"fill " + (x + 9) + " " + y + " " + (z - 8) + " " + (x + 9) + " " + (y + 4) + " " + (z - 8) + " minecraft:spruce_log",
					// Steinhuegel mit einem versteckten Diamanterz
					"fill " + (x - 4) + " " + y + " " + (z + 10) + " " + (x + 4) + " " + (y + 5) + " " + (z + 18) + " minecraft:stone",
					"setblock " + x + " " + (y + 1) + " " + (z + 14) + " minecraft:diamond_ore",
			};
			for (String c : cmds) sp.getServer().runCommand(c);
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(20);

			// 1) Holz ohne KI
			ctx.runOnClient(mc -> Bot.INSTANCE.enqueue(List.of(TaskFactory.wood(12)), true));
			int t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 180);
			int logs = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.OAK_LOG)
					+ Bot.countItem(mc.player, Items.BIRCH_LOG) + Bot.countItem(mc.player, Items.SPRUCE_LOG));
			LOG.info("Holz-Test: {} Staemme nach {} Ticks", logs, t);
			ctx.runOnClient(mc -> {
				var pl = mc.player;
				for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, pl.getBoundingBox().inflate(30))) {
					LOG.info("Liegengeblieben: {} x{} bei {} (Spieler {})", e.getItem().getItem(), e.getItem().getCount(), e.blockPosition(), pl.blockPosition());
				}
			});
			if (logs < 12) throw new AssertionError("Zu wenig Holz: " + logs);

			// 2) Grok-Antwort auswerten (ohne Netz) -> Diamant im Huegel ausgraben
			sp.getServer().runCommand("give @a minecraft:iron_pickaxe");
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> Assistant.handleAnswer("""
					```json
					{"reply":"Alles klar, ich hole dir einen Diamanten!","replace":true,
					 "tasks":[{"type":"mine","label":"1 Diamant","blocks":["minecraft:diamond_ore"],"item":"minecraft:diamond","count":1,"y":-58}]}
					```"""));
			if (!ctx.computeOnClient(mc -> Bot.INSTANCE.isActive())) throw new AssertionError("Grok-Antwort ergab keinen Auftrag");
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 180);
			int dia = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.DIAMOND));
			LOG.info("Diamant-Test: {} Diamanten nach {} Ticks", dia, t);
			if (dia < 1) throw new AssertionError("Kein Diamant gefunden");

			// 3) Menue oeffnen und Bildschirmfoto
			ctx.setScreen(GrokScreen::new);
			ctx.waitTicks(10);
			ctx.takeScreenshot("grokbot-menu");
			ctx.setScreen(() -> new de.glowcube.grokbot.gui.SettingsScreen(null));
			ctx.waitTicks(5);
			ctx.takeScreenshot("grokbot-settings");
			ctx.setScreen(() -> null);
			ctx.takeScreenshot("grokbot-world");
		}
	}
}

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

			// 2) Craften ueber eine Grok-Antwort: Bretter -> Stoecke -> Werkbank -> Holzspitzhacke
			ctx.runOnClient(mc -> Assistant.handleAnswer("""
					{"reply":"Ich crafte dir eine Holzspitzhacke.","replace":true,
					 "tasks":[{"type":"craft","item":"minecraft:wooden_pickaxe","count":1}]}"""));
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 120);
			int woodPick = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.WOODEN_PICKAXE));
			int table = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.CRAFTING_TABLE));
			boolean clean = ctx.computeOnClient(mc -> mc.player.containerMenu == mc.player.inventoryMenu && mc.gui.screen() == null);
			LOG.info("Craft-Test: Holzspitzhacke={} Werkbank zurueck={} Menue zu={} nach {} Ticks", woodPick, table, clean, t);
			if (woodPick < 1) throw new AssertionError("Keine Holzspitzhacke gecraftet");
			if (!clean) throw new AssertionError("Crafting-Menue blieb offen");

			// 3) Spitzhacke fast kaputt -> beim Steinabbau automatisch eine neue craften
			sp.getServer().runCommand("clear @a minecraft:wooden_pickaxe");
			sp.getServer().runCommand("give @a minecraft:wooden_pickaxe[damage=58]");
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(5);
			int cobbleBefore = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.COBBLESTONE));
			ctx.runOnClient(mc -> Bot.INSTANCE.enqueue(List.of(TaskFactory.stone(5)), true));
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 180);
			int cobble = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.COBBLESTONE)) - cobbleBefore;
			int goodPicks = ctx.computeOnClient(mc -> {
				int n = 0;
				var inv = mc.player.getInventory();
				for (int i = 0; i < 36; i++) {
					var st = inv.getItem(i);
					if (st.is(Items.WOODEN_PICKAXE) && st.getDamageValue() < 50) n++;
				}
				return n;
			});
			LOG.info("Werkzeug-Test: Bruchstein={} neue Holzspitzhacke={} nach {} Ticks", cobble, goodPicks, t);
			if (goodPicks < 1) throw new AssertionError("Keine neue Spitzhacke gecraftet");
			if (cobble < 5) throw new AssertionError("Zu wenig Bruchstein: " + cobble);

			// 4) Diamant: braucht Eisenspitzhacke, es gibt nur 3 Eisenbarren -> erst craften, dann graben
			sp.getServer().runCommand("give @a minecraft:iron_ingot 3");
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> Assistant.handleAnswer("""
					```json
					{"reply":"Alles klar, ich hole dir einen Diamanten!","replace":true,
					 "tasks":[{"type":"mine","label":"1 Diamant","blocks":["minecraft:diamond_ore"],"item":"minecraft:diamond","count":1,"y":-58}]}
					```"""));
			if (!ctx.computeOnClient(mc -> Bot.INSTANCE.isActive())) throw new AssertionError("Grok-Antwort ergab keinen Auftrag");
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 240);
			int dia = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.DIAMOND));
			int ironPick = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.IRON_PICKAXE));
			LOG.info("Diamant-Test: {} Diamanten, Eisenspitzhacke={} nach {} Ticks", dia, ironPick, t);
			if (ironPick < 1) throw new AssertionError("Keine Eisenspitzhacke gecraftet");
			if (dia < 1) throw new AssertionError("Kein Diamant gefunden");

			// 5) Allgemein: leeres Inventar, 3 Leitern -> Holz faellen, Bretter, Stoecke, Werkbank, Leitern
			BlockPos now = sp.getServer().computeOnServer(sv -> sv.getPlayerList().getPlayers().getFirst().blockPosition());
			sp.getServer().runCommand("clear @a");
			sp.getServer().runCommand("fill " + (now.getX() + 4) + " " + now.getY() + " " + (now.getZ() + 4) + " "
					+ (now.getX() + 4) + " " + (now.getY() + 3) + " " + (now.getZ() + 4) + " minecraft:birch_log");
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> Assistant.handleAnswer("""
					{"reply":"Ich baue dir 3 Leitern.","replace":true,
					 "tasks":[{"type":"craft","item":"minecraft:ladder","count":3}]}"""));
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 180);
			int ladders = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.LADDER));
			LOG.info("Leiter-Test: {} Leitern nach {} Ticks", ladders, t);
			if (ladders < 3) throw new AssertionError("Zu wenig Leitern: " + ladders);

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

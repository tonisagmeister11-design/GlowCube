package de.glowcube.groqbot.test;

import de.glowcube.groqbot.ai.Assistant;
import de.glowcube.groqbot.bot.Bot;
import de.glowcube.groqbot.bot.TaskFactory;
import de.glowcube.groqbot.gui.GroqScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Startet eine Testwelt und laesst den Bot wirklich Holz und Diamanten abbauen. */
public class GroqBotGameTest implements FabricClientGameTest {
	private static final Logger LOG = LoggerFactory.getLogger("groqbot-test");

	private static int zombies(net.minecraft.server.MinecraftServer sv) {
		int n = 0;
		for (var e : sv.overworld().getAllEntities()) if (e.getType() == net.minecraft.world.entity.EntityTypes.ZOMBIE && e.isAlive()) n++;
		return n;
	}

	@Override
	public void runTest(ClientGameTestContext ctx) {
		if (Boolean.getBoolean("groqbot.onlySeedTest")) return;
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

			// 2) Craften ueber eine Groq-Antwort: Bretter -> Stoecke -> Werkbank -> Holzspitzhacke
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
			if (!ctx.computeOnClient(mc -> Bot.INSTANCE.isActive())) throw new AssertionError("Groq-Antwort ergab keinen Auftrag");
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

			// 6) Verteidigen: beim Holzfällen greift ein Zombie an -> mit dem Schwert aus dem Inventar besiegen
			BlockPos f = sp.getServer().computeOnServer(sv -> sv.getPlayerList().getPlayers().getFirst().blockPosition());
			int fx = f.getX(), fy = f.getY(), fz = f.getZ();
			for (String c : new String[] {
					"difficulty easy",
					"time set day",
					"clear @a",
					"fill " + (fx - 14) + " " + (fy - 1) + " " + (fz - 14) + " " + (fx + 14) + " " + (fy - 1) + " " + (fz + 14) + " minecraft:stone",
					"fill " + (fx - 14) + " " + fy + " " + (fz - 14) + " " + (fx + 14) + " " + (fy + 8) + " " + (fz + 14) + " minecraft:air",
					"fill " + (fx + 7) + " " + fy + " " + (fz + 1) + " " + (fx + 7) + " " + (fy + 4) + " " + (fz + 1) + " minecraft:oak_log",
					"item replace entity @a container.20 with minecraft:stone_sword",
					"give @a minecraft:wooden_pickaxe",
					"give @a minecraft:bread 8",
			}) sp.getServer().runCommand(c);
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> Bot.INSTANCE.enqueue(List.of(TaskFactory.wood(4)), true));
			ctx.waitTicks(10);
			sp.getServer().runCommand("summon minecraft:zombie " + (fx - 4) + " " + fy + " " + (fz - 2) + " {PersistenceRequired:1b}");
			sp.getServer().runCommand("effect give @e[type=minecraft:zombie] minecraft:fire_resistance infinite 0 true");
			t = sp.getServer().waitFor(sv -> zombies(sv) == 0, 20 * 60);
			boolean swordInHotbar = ctx.computeOnClient(mc -> {
				var inv = mc.player.getInventory();
				for (int i = 0; i < 9; i++) if (inv.getItem(i).is(Items.STONE_SWORD)) return true;
				return false;
			});
			float hp = ctx.computeOnClient(mc -> mc.player.getHealth());
			LOG.info("Kampf-Test: Zombie besiegt nach {} Ticks, Schwert in der Hotbar={}, Leben={}", t, swordInHotbar, hp);
			if (!swordInHotbar) throw new AssertionError("Schwert wurde nicht genommen");
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 120);
			int logs6 = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.OAK_LOG));
			LOG.info("Kampf-Test: danach weiter Holz gefällt: {} Stämme nach {} Ticks", logs6, t);
			if (logs6 < 4) throw new AssertionError("Nach dem Kampf nicht weitergemacht: " + logs6);

			// 7) Hunger ohne Essen: Kühe jagen, essen, dann den Auftrag fertig machen
			f = sp.getServer().computeOnServer(sv -> sv.getPlayerList().getPlayers().getFirst().blockPosition());
			int hx = f.getX(), hy = f.getY(), hz = f.getZ();
			for (String c : new String[] {
					"time set day",
					"clear @a",
					"fill " + (hx - 16) + " " + (hy - 1) + " " + (hz - 16) + " " + (hx + 16) + " " + (hy - 1) + " " + (hz + 16) + " minecraft:grass_block",
					"fill " + (hx - 16) + " " + hy + " " + (hz - 16) + " " + (hx + 16) + " " + (hy + 8) + " " + (hz + 16) + " minecraft:air",
					"fill " + (hx - 8) + " " + hy + " " + (hz + 6) + " " + (hx - 8) + " " + (hy + 4) + " " + (hz + 6) + " minecraft:birch_log",
					"give @a minecraft:wooden_sword",
			}) sp.getServer().runCommand(c);
			for (int i = 0; i < 5; i++) {
				sp.getServer().runCommand("summon minecraft:cow " + (hx + 6 + i) + " " + hy + " " + (hz - 5 + 2 * i) + " {Age:0}");
			}
			sp.getServer().runOnServer(sv -> {
				var pl = sv.getPlayerList().getPlayers().getFirst();
				pl.getFoodData().setFoodLevel(8);
				pl.getFoodData().setSaturation(0);
			});
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> Bot.INSTANCE.enqueue(List.of(TaskFactory.wood(3)), true));
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 240);
			int food = ctx.computeOnClient(mc -> mc.player.getFoodData().getFoodLevel());
			int beef = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.BEEF));
			int birch = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.BIRCH_LOG));
			int cowsLeft = sp.getServer().computeOnServer(sv -> {
				int n = 0;
				for (var e : sv.overworld().getAllEntities()) if (e.getType() == net.minecraft.world.entity.EntityTypes.COW) n++;
				return n;
			});
			LOG.info("Hunger-Test: Hunger={} rohes Rind={} Kuehe uebrig={} Birke={} nach {} Ticks", food, beef, cowsLeft, birch, t);
			if (food <= 8) throw new AssertionError("Nichts gegessen, Hunger=" + food);
			if (birch < 3) throw new AssertionError("Nach dem Jagen nicht weitergemacht: " + birch);

			// 8) Escape gedrückt (Pause-Menü offen): Bot spielt weiter - Baum fällen, Werkbank, Spitzhacke, essen
			f = sp.getServer().computeOnServer(sv -> sv.getPlayerList().getPlayers().getFirst().blockPosition());
			int ex = f.getX(), ey = f.getY(), ez = f.getZ();
			for (String c : new String[] {
					"time set day",
					"clear @a",
					"kill @e[type=minecraft:cow]",
					"fill " + (ex - 10) + " " + (ey - 1) + " " + (ez - 10) + " " + (ex + 10) + " " + (ey - 1) + " " + (ez + 10) + " minecraft:stone",
					"fill " + (ex - 10) + " " + ey + " " + (ez - 10) + " " + (ex + 10) + " " + (ey + 8) + " " + (ez + 10) + " minecraft:air",
					"fill " + (ex + 5) + " " + ey + " " + (ez - 4) + " " + (ex + 5) + " " + (ey + 4) + " " + (ez - 4) + " minecraft:oak_log",
					"give @a minecraft:bread 3",
			}) sp.getServer().runCommand(c);
			sp.getServer().runOnServer(sv -> {
				var pl = sv.getPlayerList().getPlayers().getFirst();
				pl.getFoodData().setFoodLevel(10);
				pl.getFoodData().setSaturation(0);
			});
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(5);
			ctx.setScreen(() -> new net.minecraft.client.gui.screens.PauseScreen(true));
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> Bot.INSTANCE.enqueue(List.of(de.glowcube.groqbot.bot.Task.Craft.of(Items.WOODEN_PICKAXE, 1)), true));
			ctx.waitTicks(20);
			boolean pausedDuring = ctx.computeOnClient(mc -> mc.isPaused());
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 180);
			int pick8 = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.WOODEN_PICKAXE));
			int food8 = ctx.computeOnClient(mc -> mc.player.getFoodData().getFoodLevel());
			String screen8 = ctx.computeOnClient(mc -> String.valueOf(mc.gui.screen() == null ? null : mc.gui.screen().getClass().getSimpleName()));
			boolean pausedAfter = ctx.computeOnClient(mc -> mc.isPaused());
			LOG.info("Escape-Test: Spitzhacke={} Hunger={} Menue={} pausiert waehrend={} danach={} nach {} Ticks",
					pick8, food8, screen8, pausedDuring, pausedAfter, t);
			if (pausedDuring) throw new AssertionError("Spiel war pausiert, obwohl der Bot arbeitet");
			if (pick8 < 1) throw new AssertionError("Mit offenem Pause-Menue keine Spitzhacke gecraftet");
			if (food8 <= 10) throw new AssertionError("Mit offenem Pause-Menue nicht gegessen");
			if (!"PauseScreen".equals(screen8)) throw new AssertionError("Pause-Menue wurde geschlossen: " + screen8);
			ctx.setScreen(() -> null);
			sp.getServer().runCommand("difficulty peaceful");

			// 9) Diamant tief unten + Inventar voller Kram: Treppe runter, Kram wegwerfen, Diamant einsammeln
			f = sp.getServer().computeOnServer(sv -> sv.getPlayerList().getPlayers().getFirst().blockPosition());
			int dx9 = f.getX(), dz9 = f.getZ();
			for (String c : new String[] {
					"fill " + (dx9 - 10) + " -63 " + (dz9 - 10) + " " + (dx9 + 10) + " -30 " + (dz9 + 10) + " minecraft:stone",
					"fill " + (dx9 - 10) + " -29 " + (dz9 - 10) + " " + (dx9 + 10) + " -20 " + (dz9 + 10) + " minecraft:air",
					"setblock " + (dx9 + 6) + " -57 " + (dz9 + 2) + " minecraft:diamond_ore",
					"tp @a " + dx9 + " -29 " + dz9,
					"clear @a",
					"item replace entity @a container.0 with minecraft:iron_pickaxe",
			}) sp.getServer().runCommand(c);
			for (int i = 1; i < 36; i++) {
				String junk = i < 21 ? "minecraft:dirt" : i < 31 ? "minecraft:cobblestone" : "minecraft:gravel";
				sp.getServer().runCommand("item replace entity @a container." + i + " with " + junk + " 64");
			}
			sp.getConnection().waitForClientboundPackets();
			ctx.waitTicks(10);
			ctx.runOnClient(mc -> Assistant.handleAnswer("""
					{"reply":"Ich hole dir einen Diamanten.","replace":true,
					 "tasks":[{"type":"mine","label":"1 Diamant","blocks":["#minecraft:diamond_ores"],"item":"minecraft:diamond","count":1,"y":-58}]}"""));
			t = ctx.waitFor(mc -> !Bot.INSTANCE.isActive(), 20 * 180);
			int dia9 = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.DIAMOND));
			int dirt9 = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.DIRT));
			int cob9 = ctx.computeOnClient(mc -> Bot.countItem(mc.player, Items.COBBLESTONE));
			int y9 = ctx.computeOnClient(mc -> mc.player.blockPosition().getY());
			LOG.info("Tief-Test: Diamanten={} Erde={} Bruchstein={} Hoehe={} nach {} Ticks", dia9, dirt9, cob9, y9, t);
			if (dia9 < 1) throw new AssertionError("Kein Diamant (Inventar voll / zu tief?)");
			if (dirt9 >= 20 * 64) throw new AssertionError("Kein Kram weggeworfen");

			// Menue oeffnen und Bildschirmfoto
			ctx.setScreen(GroqScreen::new);
			ctx.waitTicks(10);
			ctx.takeScreenshot("groqbot-menu");
			ctx.setScreen(() -> new de.glowcube.groqbot.gui.SettingsScreen(null));
			ctx.waitTicks(5);
			ctx.takeScreenshot("groqbot-settings");
			ctx.setScreen(() -> null);
			ctx.takeScreenshot("groqbot-world");
		}
	}
}

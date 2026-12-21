package de.glowcube.groqbot.seed;

import kaptainwutax.seedcrackerX.api.SeedCrackerAPI;
import net.minecraft.client.Minecraft;

/** Wird von SeedCrackerX aufgerufen, sobald genau ein Welt-Seed übrig ist (Entrypoint "seedcrackerx"). */
public class SeedHook implements SeedCrackerAPI {
	@Override
	public void pushWorldSeed(long seed) {
		Minecraft.getInstance().execute(() -> SeedManager.INSTANCE.found(seed, "aus Strukturen geknackt"));
	}
}

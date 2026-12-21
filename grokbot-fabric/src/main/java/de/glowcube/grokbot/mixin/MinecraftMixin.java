package de.glowcube.grokbot.mixin;

import de.glowcube.grokbot.bot.Bot;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla bricht in continueAttack jeden Tick das Abbauen ab, wenn die linke
 * Maustaste nicht gedrueckt ist. Solange der Bot abbaut, uebernimmt er hier.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void grokbot$continueAttack(boolean leftClick, CallbackInfo ci) {
		if (Bot.INSTANCE.handleAttack((Minecraft) (Object) this)) {
			ci.cancel();
		}
	}
}

package de.glowcube.groqbot.mixin;

import de.glowcube.groqbot.bot.Bot;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Im Einzelspieler hält ein offenes Menü (z.B. Escape oder Fenster im Hintergrund) das Spiel an.
 * Solange der Bot einen Auftrag hat, läuft die Welt weiter.
 */
@Mixin(Gui.class)
public abstract class GuiMixin {
	@Inject(method = "isPausing", at = @At("HEAD"), cancellable = true)
	private void groqbot$isPausing(CallbackInfoReturnable<Boolean> cir) {
		if (Bot.INSTANCE.isActive() && ((Gui) (Object) this).overlay() == null) {
			cir.setReturnValue(false);
		}
	}
}

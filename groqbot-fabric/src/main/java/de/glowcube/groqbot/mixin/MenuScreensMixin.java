package de.glowcube.groqbot.mixin;

import de.glowcube.groqbot.bot.Bot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Öffnet der Bot eine Werkbank, während du ein Menü offen hast (Pause, GroqBot-Menü, Chat),
 * bekommt er die Werkbank, ohne dass dein Menü dafür zugeht.
 */
@Mixin(MenuScreens.class)
public abstract class MenuScreensMixin {
	@Inject(method = "create", at = @At("HEAD"), cancellable = true)
	private static <T extends AbstractContainerMenu> void groqbot$create(MenuType<T> type, Minecraft mc, int id, Component title, CallbackInfo ci) {
		if (Bot.INSTANCE.openMenuHidden(mc, type, id)) ci.cancel();
	}
}

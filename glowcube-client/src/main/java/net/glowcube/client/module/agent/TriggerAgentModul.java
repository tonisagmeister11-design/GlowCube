package net.glowcube.client.module.agent;

import net.glowcube.client.core.Category;
import net.glowcube.client.core.Module;
import net.glowcube.client.render.Netz;
import net.minecraft.network.chat.Component;

/**
 * Schalter fuer den Trigger-Agent des GlowCube-Server-Plugins: an holt ihn
 * ({@code /triggeragent}), aus schickt ihn weg ({@code /triggeragent stop}).
 * Das Ziel waehlt man danach mit einem Linksklick auf einen Spieler. Ohne
 * das Plugin (und ohne die Berechtigung glowcube.trigger) gibt es ihn nicht.
 */
public final class TriggerAgentModul extends Module {
    public TriggerAgentModul() {
        super("Trigger-Agent", "Plugin-Agent: baut alles ab, was ein angeklickter Spieler setzt", Category.AGENT);
    }

    @Override
    public void onEnable() {
        if (!inGame()) {
            return;
        }
        if (mc.getSingleplayerServer() != null) {
            Netz.nachricht(Component.literal("[GlowCube] Den Trigger-Agent gibt es nur auf einem Server mit dem "
                    + "GlowCube-Plugin (Berechtigung glowcube.trigger)."), false);
            setEnabledSilently(false);
            return;
        }
        player().connection.sendCommand("triggeragent");
    }

    @Override
    public void onDisable() {
        if (inGame() && mc.getSingleplayerServer() == null) {
            player().connection.sendCommand("triggeragent stop");
        }
    }

    @Override
    public boolean bleibtNachWeltwechsel() {
        return false;
    }
}

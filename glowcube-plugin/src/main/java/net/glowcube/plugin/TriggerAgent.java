package net.glowcube.plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Trigger-Agent: ein Agent, der alles wieder abbaut, was ein bestimmter
 * Spieler setzt.
 *
 * <ul>
 *   <li>{@code /triggeragent} holt ihn neben dich.</li>
 *   <li>Danach heuert ein Linksklick auf einen Spieler ihn auf diesen an
 *       (der Schlag selbst richtet keinen Schaden an).</li>
 *   <li>Jeder Block, den das Ziel setzt, kommt in seine Liste; er geht hin
 *       und baut ihn ab. Ohne Arbeit folgt er dem Ziel.</li>
 *   <li>{@code /triggeragent ziel} waehlt ein neues Ziel,
 *       {@code /triggeragent stop} schickt ihn weg.</li>
 * </ul>
 *
 * <p>Nur mit der Berechtigung {@code glowcube.trigger} (Standard: nur OPs).
 * Spieler mit {@code glowcube.trigger.immun} koennen nicht als Ziel gewaehlt
 * werden.
 */
final class TriggerAgent implements Listener, CommandExecutor {
    private static final int MAX_LISTE = 512;
    private static final double TEMPO = 0.6;
    private static final double ARM = 3.5;
    private static final int SCHLAG_TICKS = 6;

    private final GlowCubeAgentPlugin plugin;
    private final Map<UUID, Einsatz> einsaetze = new HashMap<>();

    TriggerAgent(GlowCubeAgentPlugin plugin) {
        this.plugin = plugin;
    }

    /** Ein gesetzter Block, der weg soll. */
    private record Auftrag(UUID welt, int x, int y, int z, Material art) {
        Block block() {
            World w = Bukkit.getWorld(welt);
            return w == null ? null : w.getBlockAt(x, y, z);
        }
    }

    /** Ein laufender Agent: Besitzer, Koerper, Ziel und Arbeitsliste. */
    private static final class Einsatz {
        final UUID besitzer;
        LivingEntity koerper;
        UUID ziel;
        String zielName;
        final ArrayDeque<Auftrag> liste = new ArrayDeque<>();
        int schlag;
        int abgebaut;

        Einsatz(UUID besitzer) {
            this.besitzer = besitzer;
        }
    }

    // ------------------------------------------------------------- Befehl

    @Override
    public boolean onCommand(CommandSender sender, Command befehl, String label, String[] args) {
        if (!(sender instanceof Player spieler)) {
            sender.sendMessage("Nur fuer Spieler.");
            return true;
        }
        if (!spieler.hasPermission("glowcube.trigger")) {
            sagen(spieler, NamedTextColor.RED, "Dafuer fehlt dir die Berechtigung glowcube.trigger.");
            return true;
        }
        String was = args.length == 0 ? "" : args[0].toLowerCase(java.util.Locale.ROOT);
        Einsatz e = einsaetze.get(spieler.getUniqueId());
        switch (was) {
            case "stop", "weg" -> {
                if (e == null) {
                    sagen(spieler, NamedTextColor.YELLOW, "Du hast keinen Trigger-Agent.");
                } else {
                    entfernen(e);
                    einsaetze.remove(spieler.getUniqueId());
                    sagen(spieler, NamedTextColor.AQUA, "Trigger-Agent ist weg (" + e.abgebaut + " Bloecke abgebaut).");
                }
            }
            case "ziel" -> {
                if (e == null) {
                    sagen(spieler, NamedTextColor.YELLOW, "Erst /triggeragent - dann ein Ziel waehlen.");
                } else {
                    e.ziel = null;
                    e.zielName = null;
                    e.liste.clear();
                    sagen(spieler, NamedTextColor.AQUA, "Linksklick auf einen Spieler heuert den Trigger-Agent an.");
                }
            }
            case "info" -> sagen(spieler, NamedTextColor.AQUA, e == null ? "Kein Trigger-Agent unterwegs."
                    : "Ziel: " + (e.zielName == null ? "noch keins" : e.zielName) + " · offen: " + e.liste.size()
                    + " · abgebaut: " + e.abgebaut);
            default -> {
                if (e != null && e.koerper != null && e.koerper.isValid()) {
                    sagen(spieler, NamedTextColor.YELLOW,
                            "Dein Trigger-Agent ist schon da. /triggeragent ziel, info oder stop.");
                    return true;
                }
                Einsatz neu = new Einsatz(spieler.getUniqueId());
                if (!koerperBauen(neu, spieler.getLocation())) {
                    sagen(spieler, NamedTextColor.RED, "Der Trigger-Agent konnte nicht erscheinen.");
                    return true;
                }
                einsaetze.put(spieler.getUniqueId(), neu);
                sagen(spieler, NamedTextColor.AQUA,
                        "Trigger-Agent ist da. Linksklick auf einen Spieler heuert ihn an.");
            }
        }
        return true;
    }

    private boolean koerperBauen(Einsatz e, Location bei) {
        Location platz = bei.clone().add(1.5, 0, 0);
        LivingEntity neu;
        try {
            neu = (LivingEntity) bei.getWorld().spawnEntity(platz, EntityType.MANNEQUIN);
        } catch (RuntimeException fehler) {
            plugin.getLogger().warning("Trigger-Agent konnte nicht erscheinen: " + fehler);
            return false;
        }
        neu.setGravity(false);
        neu.setInvulnerable(true);
        neu.setPersistent(false);
        neu.setCollidable(false);
        neu.setCustomNameVisible(true);
        if (neu.getEquipment() != null) {
            neu.getEquipment().setItemInMainHand(new ItemStack(Material.DIAMOND_PICKAXE));
        }
        e.koerper = neu;
        bei.getWorld().spawnParticle(Particle.PORTAL, platz.clone().add(0, 1, 0), 40, 0.3, 0.6, 0.3, 0.05);
        namen(e);
        return true;
    }

    // ------------------------------------------------------------ Ereignisse

    /** Linksklick des Besitzers auf einen Spieler: Ziel waehlen, kein Schaden. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void beimSchlag(EntityDamageByEntityEvent ereignis) {
        if (!(ereignis.getDamager() instanceof Player besitzer) || !(ereignis.getEntity() instanceof Player ziel)) {
            return;
        }
        Einsatz e = einsaetze.get(besitzer.getUniqueId());
        if (e == null || e.ziel != null) {
            return;
        }
        ereignis.setCancelled(true);
        if (ziel.hasPermission("glowcube.trigger.immun")) {
            sagen(besitzer, NamedTextColor.RED, ziel.getName() + " ist gegen den Trigger-Agent geschuetzt.");
            return;
        }
        e.ziel = ziel.getUniqueId();
        e.zielName = ziel.getName();
        e.liste.clear();
        namen(e);
        sagen(besitzer, NamedTextColor.AQUA, "Trigger-Agent ist auf " + ziel.getName()
                + " angesetzt: alles, was er setzt, wird abgebaut.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void beimSetzen(BlockPlaceEvent ereignis) {
        UUID wer = ereignis.getPlayer().getUniqueId();
        Block b = ereignis.getBlockPlaced();
        for (Einsatz e : einsaetze.values()) {
            if (wer.equals(e.ziel) && e.liste.size() < MAX_LISTE) {
                e.liste.add(new Auftrag(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ(), b.getType()));
            }
        }
    }

    @EventHandler
    public void beimVerlassen(PlayerQuitEvent ereignis) {
        Einsatz e = einsaetze.remove(ereignis.getPlayer().getUniqueId());
        if (e != null) {
            entfernen(e);
        }
    }

    // ----------------------------------------------------------------- Tick

    void tick() {
        for (Iterator<Einsatz> it = einsaetze.values().iterator(); it.hasNext(); ) {
            Einsatz e = it.next();
            if (e.koerper == null || !e.koerper.isValid()) {
                it.remove();
                continue;
            }
            arbeiten(e);
        }
    }

    private void arbeiten(Einsatz e) {
        // Was schon weg oder anders ist, faellt aus der Liste.
        while (!e.liste.isEmpty()) {
            Block b = e.liste.peek().block();
            if (b != null && b.getType() == e.liste.peek().art()) {
                break;
            }
            e.liste.poll();
            e.schlag = 0;
        }
        if (e.liste.isEmpty()) {
            Player ziel = e.ziel == null ? null : Bukkit.getPlayer(e.ziel);
            Player besitzer = Bukkit.getPlayer(e.besitzer);
            Player folgen = ziel != null ? ziel : besitzer;
            if (folgen != null) {
                gehenZu(e, folgen.getLocation(), 3.0, folgen.getEyeLocation());
            }
            return;
        }
        Block b = e.liste.peek().block();
        Location mitte = b.getLocation().add(0.5, 0.5, 0.5);
        if (!gehenZu(e, mitte, ARM - 1, mitte)) {
            e.schlag = 0;
            return;
        }
        if (e.schlag++ % 3 == 0) {
            e.koerper.swingMainHand();
        }
        if (e.schlag >= SCHLAG_TICKS) {
            b.breakNaturally(new ItemStack(Material.DIAMOND_PICKAXE), true);
            e.liste.poll();
            e.schlag = 0;
            e.abgebaut++;
            namen(e);
        }
    }

    /**
     * Gleitet auf einen Ort zu; liefert true, sobald er nah genug ist. Ist der
     * Ort weit weg oder in einer anderen Welt, springt er direkt hin.
     */
    private boolean gehenZu(Einsatz e, Location ort, double nah, Location blick) {
        Location hier = e.koerper.getLocation();
        if (!hier.getWorld().equals(ort.getWorld()) || hier.distanceSquared(ort) > 48 * 48) {
            Location sprung = ort.clone().add(1.5, 0, 0);
            hier.getWorld().spawnParticle(Particle.PORTAL, hier.clone().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.05);
            e.koerper.teleport(sprung);
            sprung.getWorld().playSound(sprung, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.2f);
            return false;
        }
        Vector weg = ort.toVector().subtract(hier.toVector());
        double abstand = weg.length();
        Location neu = hier.clone();
        if (abstand > nah) {
            Vector schritt = weg.normalize().multiply(Math.min(TEMPO, abstand - nah));
            neu.add(schritt);
        }
        Vector schau = blick.toVector().subtract(neu.clone().add(0, 1.6, 0).toVector());
        if (schau.lengthSquared() > 1e-6) {
            neu.setDirection(schau);
        }
        e.koerper.teleport(neu);
        return abstand <= nah + 0.05;
    }

    // ---------------------------------------------------------------- Rest

    private void namen(Einsatz e) {
        String text = "Trigger-Agent" + (e.zielName == null ? " · wartet auf Ziel" : " → " + e.zielName)
                + (e.abgebaut > 0 ? " · " + e.abgebaut + " abgebaut" : "");
        e.koerper.customName(Component.text(text, NamedTextColor.LIGHT_PURPLE));
    }

    private void entfernen(Einsatz e) {
        if (e.koerper != null && e.koerper.isValid()) {
            Location l = e.koerper.getLocation();
            l.getWorld().spawnParticle(Particle.POOF, l.clone().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.05);
            e.koerper.remove();
        }
    }

    void allesEntfernen() {
        for (Einsatz e : einsaetze.values()) {
            entfernen(e);
        }
        einsaetze.clear();
    }

    private static void sagen(Player spieler, NamedTextColor farbe, String text) {
        spieler.sendMessage(Component.text("[Trigger-Agent] " + text, farbe));
    }
}

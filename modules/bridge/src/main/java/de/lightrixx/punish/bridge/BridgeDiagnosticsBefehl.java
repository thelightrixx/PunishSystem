package de.lightrixx.punish.bridge;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

public final class BridgeDiagnosticsBefehl implements CommandExecutor, TabCompleter {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeDiagnosticsBefehl.class);
    private static final long SYNC_WARN_MILLIS = 10L * 60L * 1000L;

    public record ChatfilterInfo(boolean aktiv, String detail) {
    }

    private final BridgeKonfiguration config;
    private final KanalClient kanal;
    private final MuteCache muteCache;
    private final Supplier<String> versionLieferant;
    private final Supplier<String> proxyVersionLieferant;
    private final Supplier<ChatfilterInfo> chatfilterLieferant;
    private final MiniMessage miniMessage;

    public BridgeDiagnosticsBefehl(BridgeKonfiguration config,
                                   KanalClient kanal,
                                   MuteCache muteCache,
                                   Supplier<String> versionLieferant,
                                   Supplier<String> proxyVersionLieferant,
                                   Supplier<ChatfilterInfo> chatfilterLieferant) {
        this.config = Objects.requireNonNull(config, "Die Konfiguration darf nicht null sein.");
        this.kanal = kanal;
        this.muteCache = muteCache;
        this.versionLieferant = Objects.requireNonNull(versionLieferant, "Der Versionslieferant darf nicht null sein.");
        this.proxyVersionLieferant = proxyVersionLieferant;
        this.chatfilterLieferant = Objects.requireNonNull(chatfilterLieferant, "Der Chatfilterlieferant darf nicht null sein.");
        this.miniMessage = MiniMessage.miniMessage();
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.hasPermission("punish.diagnostics")) {
            sender.sendMessage(prefixiert("<red>Dazu hast du keine Berechtigung."));
            return true;
        }
        List<Zeile> zeilen = pruefe();
        sender.sendMessage(kopf());
        int warnungen = 0;
        for (Zeile zeile : zeilen) {
            if (!zeile.ok()) {
                warnungen++;
            }
            sender.sendMessage(zeilenText(zeile));
        }
        sender.sendMessage(fuss(warnungen, zeilen.size()));
        return true;
    }

    private Component kopf() {
        return prefixiert("<yellow>Diagnose <gray>(Bridge " + escape(version()) + ")");
    }

    private Component zeilenText(Zeile zeile) {
        String status = zeile.ok() ? "<green>OK" : "<yellow>WARN";
        return mitPrefix("<gray>[" + status + "<gray>] <white>" + escape(zeile.name())
                + "<gray>: " + escape(zeile.detail()));
    }

    private Component fuss(int warnungen, int anzahl) {
        return mitPrefix("<gray>" + warnungen + " von " + anzahl + " Prüfungen mit WARN.");
    }

    private Component prefixiert(String mini) {
        try {
            Component praefix = miniMessage.deserialize(config.praefix());
            return praefix.append(Component.space()).append(miniMessage.deserialize(mini));
        } catch (Exception e) {
            return Component.text().append(Component.text("[PunishSystem] ", NamedTextColor.RED))
                    .append(Component.text(klartext(mini), NamedTextColor.GRAY)).build();
        }
    }

    private Component mitPrefix(String mini) {
        try {
            return miniMessage.deserialize(mini);
        } catch (Exception e) {
            return Component.text(klartext(mini));
        }
    }

    private static String klartext(String mini) {
        if (mini == null) {
            return "";
        }
        return mini.replaceAll("<[^>]*>", "");
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("<", "\\<").replace("%", "％");
    }

    private String version() {
        try {
            String version = versionLieferant.get();
            return version == null || version.isBlank() ? "unbekannt" : version.trim();
        } catch (Exception e) {
            return "unbekannt";
        }
    }

    record Zeile(String name, boolean ok, String detail) {
    }

    List<Zeile> pruefe() {
        List<Zeile> ergebnis = new ArrayList<>();
        String version = version();
        ergebnis.add(new Zeile("Version", !"unbekannt".equals(version), version));
        String serverName;
        try {
            serverName = config.serverName();
        } catch (Exception e) {
            LOG.debug("Servername für Diagnose nicht lesbar.", e);
            serverName = "unbekannt";
        }
        boolean nameOk = serverName != null && !"unbekannt".equalsIgnoreCase(serverName)
                && !serverName.isBlank();
        ergebnis.add(new Zeile("Server-Name", nameOk,
                nameOk ? serverName : "nicht gesetzt (Lern-Modus, fail-closed bis HELLO_ACK)"));
        ergebnis.add(pruefeKontakt());
        ergebnis.add(pruefeSync());
        ergebnis.add(pruefeTextSync());
        ergebnis.add(pruefeProxyVersion(version));
        ergebnis.add(new Zeile("Speicher", true, "RAM-Cache, Proxy ist Source of Truth"));
        boolean failClosed;
        try {
            failClosed = config.schutzFailClosed();
        } catch (Exception e) {
            LOG.debug("Schutzmodus für Diagnose nicht lesbar.", e);
            failClosed = true;
        }
        ergebnis.add(new Zeile("Schutz fail-closed", failClosed,
                failClosed ? "aktiv" : "fail-open (Legacy)"));
        boolean neverSeen;
        try {
            neverSeen = config.offlineAllowNeverSeen();
        } catch (Exception e) {
            LOG.debug("Offline-Auflösung für Diagnose nicht lesbar.", e);
            neverSeen = false;
        }
        ergebnis.add(new Zeile("Offline-Auflösung", !neverSeen,
                neverSeen ? "allow-never-seen=true (Squatting-Risiko)" : "fail-closed (empfohlen)"));
        try {
            String zone = String.valueOf(config.anzeigeZone());
            ergebnis.add(new Zeile("Anzeige-Zone", true, zone));
        } catch (Exception e) {
            ergebnis.add(new Zeile("Anzeige-Zone", false, "ungültig, nutze Europe/Berlin"));
        }
        ergebnis.add(pruefeLimits());
        ergebnis.add(pruefeEskalation());
        ChatfilterInfo info = leseChatfilter();
        boolean chatOk = !info.aktiv() || !info.detail().toLowerCase(Locale.ROOT).contains("fehlt");
        ergebnis.add(new Zeile("Chatfilter", chatOk,
                info.aktiv() ? info.detail() : "deaktiviert"));
        return List.copyOf(ergebnis);
    }

    private Zeile pruefeProxyVersion(String eigeneVersion) {
        String proxy;
        try {
            proxy = proxyVersionLieferant == null ? "" : proxyVersionLieferant.get();
        } catch (Exception e) {
            proxy = "";
        }
        proxy = proxy == null ? "" : proxy.trim();
        String eigen = eigeneVersion == null ? "unbekannt" : eigeneVersion;
        if (proxy.isEmpty() || "unbekannt".equalsIgnoreCase(proxy)) {
            return new Zeile("Proxy-Version", false, "noch keine bestätigte Version");
        }
        boolean ok = eigen.equals(proxy);
        return new Zeile("Proxy-Version", ok,
                ok ? "einheitlich (" + eigen + ")"
                        : "ABWEICHUNG (Bridge=" + eigen + ", Proxy=" + proxy + ")");
    }

    private Zeile pruefeKontakt() {
        long zuletzt = kanal == null ? 0 : kanal.letzteProxyBestaetigungMillis();
        long alter = System.currentTimeMillis() - zuletzt;
        return new Zeile("Proxy-Kontakt", zuletzt > 0 && alter >= 0 && alter <= SYNC_WARN_MILLIS,
                zuletzt == 0 ? "noch kein HELLO_ACK" : "HELLO_ACK vor " + Math.max(0, alter / 1000L) + " s");
    }

    private Zeile pruefeSync() {
        if (kanal == null || muteCache == null || !muteCache.istJeSynchronisiert()) {
            return new Zeile("Proxy-Sync", false, "noch kein vollständiger Strafabgleich");
        }
        long alter = System.currentTimeMillis() - muteCache.letzteSyncMillis();
        boolean offen = kanal.vollSyncNoetig();
        // Regulärer Vollabgleich nach 30 Minuten, dazu die gleiche Toleranz wie beim Kontakt.
        boolean aktuell = alter >= 0 && alter <= 30L * 60L * 1000L + SYNC_WARN_MILLIS;
        return new Zeile("Proxy-Sync", !offen && aktuell && pruefeKontakt().ok(),
                "Letzter vollständiger Strafabgleich vor " + Math.max(0, alter / 1000L) + " s"
                        + (offen ? " (neuer Stand ausstehend)" : aktuell ? "" : " (veraltet)"));
    }

    private Zeile pruefeTextSync() {
        boolean ok = kanal != null && kanal.textStandAkzeptiert();
        return new Zeile("Text-Sync", ok, ok ? "Textpaket übernommen"
                : "aktueller Textstand noch nicht durch eine Übernahme bestätigt");
    }

    private Zeile pruefeLimits() {
        try {
            long timeoutMax = config.timeoutMaxMinuten();
            long muteMax = config.muteMaxMinuten();
            long banMax = config.banMaxMinuten();
            long banMin = config.banMinMinuten();
            boolean ok = timeoutMax > 0 && muteMax > 0 && banMin > 0 && banMin <= banMax;
            return new Zeile("Limits", ok, "timeout-max=" + timeoutMax + ", mute-max=" + muteMax
                    + ", ban-min=" + banMin + ", ban-max=" + banMax);
        } catch (Exception e) {
            return new Zeile("Limits", false, "Konfiguration nicht lesbar");
        }
    }

    private Zeile pruefeEskalation() {
        try {
            int max = config.verstoesseMaxPunkte();
            boolean aktiv = config.warnEskalationAktiv();
            var schwellen = config.warnEskalationsSchwellen();
            if (!aktiv) {
                return new Zeile("Warn-Eskalation", true, "deaktiviert (max-punkte=" + max + ")");
            }
            int anzahlSchwellen = schwellen == null ? 0 : schwellen.size();
            boolean ok = max >= 1 && anzahlSchwellen > 0;
            return new Zeile("Warn-Eskalation", ok, ok
                    ? "aktiv, " + anzahlSchwellen + " Schwellen, max-punkte=" + max
                    : "aktiv, aber keine gültigen Schwellen");
        } catch (Exception e) {
            return new Zeile("Warn-Eskalation", false, "Konfiguration nicht lesbar");
        }
    }

    private ChatfilterInfo leseChatfilter() {
        try {
            ChatfilterInfo info = chatfilterLieferant.get();
            return info == null ? new ChatfilterInfo(false, "deaktiviert") : info;
        } catch (Exception e) {
            return new ChatfilterInfo(false, "Status nicht lesbar");
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, String @NotNull [] args) {
        return List.of();
    }
}

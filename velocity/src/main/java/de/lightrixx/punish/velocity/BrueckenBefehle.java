package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.service.MessageService;
import org.slf4j.Logger;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Prüft Befehle der Bridge gegen die aktuelle Spielerbindung und die Rechte auf dem Proxy. */
final class BrueckenBefehle {

    private final ProxyServer proxy;
    private final Logger logger;
    private volatile MessageService nachrichten;

    BrueckenBefehle(ProxyServer proxy, Logger logger) {
        this.proxy = proxy;
        this.logger = logger;
    }

    void setMessageService(MessageService nachrichten) {
        this.nachrichten = nachrichten;
    }

    static final Map<String, String> ERLAUBTE_BRIDGE_BEFEHLE = Map.ofEntries(
            Map.entry("ban", "punish.ban"),
            Map.entry("permabann", "punish.permabann"),
            Map.entry("ban-ip", "punish.banip"),
            Map.entry("unban-ip", "punish.unbanip"),
            Map.entry("ban-all", "punish.banall"),
            Map.entry("mute", "punish.mute"),
            Map.entry("mute-all", "punish.muteall"),
            Map.entry("unmute", "punish.unmute"),
            Map.entry("unmute-all", "punish.unmuteall"),
            Map.entry("mute-ip", "punish.muteip"),
            Map.entry("unmute-ip", "punish.unmuteip"),
            Map.entry("timeout", "punish.timeout"),
            Map.entry("timeout-all", "punish.timeoutall"),
            Map.entry("untimeout", "punish.untimeout"),
            Map.entry("untimeout-all", "punish.untimeoutall"),
            Map.entry("freeze", "punish.freeze"),
            Map.entry("unfreeze", "punish.unfreeze"),
            Map.entry("timeout-ip", "punish.timeoutip"),
            Map.entry("untimeout-ip", "punish.untimeoutip"),
            Map.entry("kick", "punish.kick"),
            Map.entry("kick-ip", "punish.kickip"),
            Map.entry("kick-all", "punish.kickall"),
            Map.entry("pardon", "punish.pardon"),
            Map.entry("unban", "punish.pardon"),
            Map.entry("pardon-all", "punish.pardonall"),
            Map.entry("unban-all", "punish.pardonall"),
            Map.entry("warn", "punish.warn"),
            Map.entry("punish", "punish.templates"),
            Map.entry("punish-undo", "punish.undo"),
            Map.entry("punish-stats", "punish.stats"),
            Map.entry("punish-export", "punish.export"),
            Map.entry("punish-search", "punish.search"),
            Map.entry("verstoss", "punish.verstoss"),
            Map.entry("verstoß", "punish.verstoss"),
            Map.entry("punish-note", "punish.note"),
            Map.entry("report", "punish.report"),
            Map.entry("reports", "punish.reports"),
            Map.entry("punish-status", "punish.status"),
            Map.entry("pscheck", "punish.status"),
            Map.entry("punish-history", "punish.history"),
            Map.entry("punish-edit", "punish.edit"),
            Map.entry("alts", "punish.alts"),
            Map.entry("punish-delete-ip", "punish.deleteip"),
            Map.entry("punish-version", "punish.version"),
            Map.entry("psversion", "punish.version"),
            Map.entry("punish-help", "punish.help"),
            Map.entry("pshelp", "punish.help"),
            Map.entry("chatfilter", "punish.chatfilter"),
            Map.entry("punish-fall", "punish.fall"),
            Map.entry("punish-katalog", "punish.katalog"),
            Map.entry("chatfilter-pruefung", "punish.chatfilter.pruefung"));

    static String bridgeErlaubnisFuer(String befehlOhneSlash) {
        if (befehlOhneSlash == null || befehlOhneSlash.isBlank()) {
            return null;
        }
        String roh = befehlOhneSlash.trim();
        while (roh.startsWith("/")) {
            roh = roh.substring(1).trim();
        }
        if (roh.isEmpty()) {
            return null;
        }
        String basis = tunnelBasisFuer(roh);
        if ("chatfilter".equals(basis)) {
            String[] teile = roh.split("\\s+");
            if (teile.length > 1 && "sync".equalsIgnoreCase(teile[1])) {
                return teile.length == 2 ? "punish.chatfilter.sync" : null;
            }
        }
        return ERLAUBTE_BRIDGE_BEFEHLE.get(basis);
    }

    static String tunnelBasisFuer(String befehlOhneSlash) {
        if (befehlOhneSlash == null || befehlOhneSlash.isBlank()) {
            return "";
        }
        String roh = befehlOhneSlash.trim();
        while (roh.startsWith("/")) {
            roh = roh.substring(1).trim();
        }
        if (roh.isEmpty()) {
            return "";
        }
        String basis = roh.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        return basis.substring(basis.lastIndexOf(':') + 1);
    }

    static List<String> tunnelAlternativRechte(String basis) {
        if (basis == null || basis.isBlank()) {
            return List.of();
        }
        return switch (basis.toLowerCase(Locale.ROOT)) {
            case "verstoss", "verstoß" -> List.of("punish.verstoss",
                    "punish.verstoss.add", "punish.verstoss.remove", "punish.verstoss.clear");
            case "punish-edit", "psedit" -> List.of("punish.edit",
                    "punish.verstoss", "punish.verstoss.edit", "punish.warn", "punish.note",
                    "punish.ban", "punish.mute", "punish.timeout",
                    "punish.banip", "punish.muteip", "punish.timeoutip");
            case "punish-status", "psstatus" -> List.of("punish.status",
                    "punish.own", "punish.status.server");
            case "pscheck" -> List.of("punish.status", "punish.own", "punish.status.server");
            case "punish-history", "pshistory" -> List.of("punish.history",
                    "punish.own", "punish.history.server");
            default -> List.of();
        };
    }

    private static boolean tunnelErlaubt(Player ausfuehrer, String basis, String benoetigt) {
        if (VelocitySender.hatRecht(ausfuehrer, benoetigt)) {
            return true;
        }
        for (String alternative : tunnelAlternativRechte(basis)) {
            if (VelocitySender.hatRecht(ausfuehrer, alternative)) {
                return true;
            }
        }
        return false;
    }

    void fuehreAus(UUID alsUuid, String zeile, RegisteredServer quelle) {
        String befehl = zeile == null ? "" : zeile.trim();
        while (befehl.startsWith("/")) {
            befehl = befehl.substring(1).trim();
        }
        if (befehl.isEmpty()) {
            logger.warn("Bridge-Aktion abgewiesen (leere Zeile).");
            benachrichtigeBeiAbweisung(alsUuid);
            return;
        }
        if (befehl.length() > 500) {
            logger.warn("Bridge-Aktion abgewiesen (zu lang, {} Zeichen).", befehl.length());
            benachrichtigeBeiAbweisung(alsUuid);
            return;
        }
        String basis = tunnelBasisFuer(befehl);
        String benoetigt = bridgeErlaubnisFuer(befehl);
        if (benoetigt == null) {
            logger.warn("Bridge-Aktion abgewiesen (nicht auf Allowlist): /{}",
                    sanierenFuerLog(basis));
            benachrichtigeBeiAbweisung(alsUuid);
            return;
        }
        final String ausfuehren = befehl;
        try {
            Optional<Player> spieler = alsUuid == null ? Optional.empty() : proxy.getPlayer(alsUuid);
            if (spieler.isPresent()) {
                Player ausfuehrer = spieler.get();
                if (quelle != null) {
                    try {
                        var aktuelleVerbindung = ausfuehrer.getCurrentServer();
                        if (aktuelleVerbindung.isEmpty()) {
                            logger.warn("Bridge-Aktion abgewiesen (kein aktiver Server bekannt, Quelle {}).",
                                    sanierenFuerLog(quelle.getServerInfo().getName()));
                            benachrichtigeBeiAbweisung(alsUuid);
                            return;
                        }
                        RegisteredServer aktuellerServer = aktuelleVerbindung.get().getServer();
                        String erwartet = quelle.getServerInfo().getName();
                        String aktuell = aktuellerServer.getServerInfo().getName();
                        if (!erwartet.equalsIgnoreCase(aktuell)) {
                            logger.warn("Bridge-Aktion abgewiesen (Server-Bindung: {} ist auf {}, Quelle {}).",
                                    sanierenFuerLog(ausfuehrer.getUsername()), sanierenFuerLog(aktuell),
                                    sanierenFuerLog(erwartet));
                            benachrichtigeBeiAbweisung(alsUuid);
                            return;
                        }
                    } catch (RuntimeException e) {
                        logger.warn("Bridge Server-Bindungscheck fehlgeschlagen, Aktion abgewiesen: /{}",
                                sanierenFuerLog(basis), e);
                        benachrichtigeBeiAbweisung(alsUuid);
                        return;
                    }
                }
                boolean erlaubt;
                try {
                    erlaubt = tunnelErlaubt(ausfuehrer, basis, benoetigt);
                } catch (RuntimeException e) {
                    logger.warn("Bridge-Permission-Re-Check fehlgeschlagen, Aktion abgewiesen: /{}",
                            sanierenFuerLog(basis), e);
                    return;
                }
                if (!erlaubt) {
                    logger.warn("Bridge-Aktion abgewiesen ({} fehlt {} für /{}).",
                            sanierenFuerLog(ausfuehrer.getUsername()), benoetigt, sanierenFuerLog(basis));
                    sendeKeinRecht(ausfuehrer);
                    return;
                }
                try {
                    // Direkt auf dem Proxy ausfuehren. NIEMALS spoofChatInput():
                    // Spoofed Input durchlaeuft die Chat-Pipeline und wird - wenn der
                    // Proxy-Befehl z. B. wegen fehlender Rechte nicht greift - ans
                    // Backend zurueckgereicht. Das Backend leitet erneut an den Proxy
                    // weiter -> Endlosschleife bis disconnect.exceeded_packet_rate.
                    proxy.getCommandManager().executeAsync(ausfuehrer, ausfuehren)
                            .whenComplete((angenommen, fehler) -> {
                                if (fehler != null || !Boolean.TRUE.equals(angenommen)) {
                                    meldeBefehlsfehler(ausfuehrer, fehler);
                                } else {
                                    logger.debug("Proxy hat die Bridge-Anfrage von {} angenommen.",
                                            sanierenFuerLog(ausfuehrer.getUsername()));
                                }
                            });
                } catch (RuntimeException e) {
                    meldeBefehlsfehler(ausfuehrer, e);
                }
                return;
            }
            logger.warn("Bridge-Aktion als Konsole abgewiesen (kein Konsolen-Fallback für Bridge): /{}",
                    sanierenFuerLog(basis));
        } catch (RuntimeException e) {
            logger.warn("Bridge-Aktion fehlgeschlagen: /{}", sanierenFuerLog(basis), e);
        }
    }

    private void benachrichtigeBeiAbweisung(UUID alsUuid) {
        if (alsUuid == null) {
            return;
        }
        try {
            proxy.getPlayer(alsUuid).ifPresent(this::sendeKeinRecht);
        } catch (RuntimeException e) {
            logger.debug("Abweisungs-Hinweis konnte nicht zugestellt werden.", e);
        }
    }

    private void meldeBefehlsfehler(Player spieler, Throwable fehler) {
        logger.warn("Proxy konnte die Bridge-Anfrage von {} nicht ausführen.",
                sanierenFuerLog(spieler.getUsername()), fehler);
        MessageService dienst = nachrichten;
        if (dienst != null) {
            try {
                dienst.senden(new VelocitySender(spieler), MessageKeys.AKTION_FEHLGESCHLAGEN);
            } catch (RuntimeException e) {
                logger.warn("Fehlermeldung zur Bridge-Anfrage konnte nicht zugestellt werden.", e);
            }
        }
    }

    private void sendeKeinRecht(Player ausfuehrer) {
        MessageService dienst = nachrichten;
        if (dienst == null || ausfuehrer == null) {
            return;
        }
        try {
            dienst.senden(new VelocitySender(ausfuehrer), MessageKeys.KEIN_RECHT);
        } catch (RuntimeException e) {
            logger.debug("Kein-Recht-Hinweis konnte nicht gesendet werden.", e);
        }
    }

    private static String sanierenFuerLog(String wert) {
        if (wert == null) {
            return "";
        }
        StringBuilder bereinigt = new StringBuilder(Math.min(wert.length(), 128));
        for (int i = 0; i < wert.length() && bereinigt.length() < 80; i++) {
            char c = wert.charAt(i);
            if (c == '\r' || c == '\n' || c == 0x1B) {
                bereinigt.append(' ');
            } else if (c < 0x20 || c == 0x7F) {
                continue;
            } else {
                bereinigt.append(c);
            }
        }
        return bereinigt.toString();
    }
}

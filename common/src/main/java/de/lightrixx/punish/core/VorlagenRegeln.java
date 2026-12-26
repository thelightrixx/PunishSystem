package de.lightrixx.punish.core;

import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.util.TimeParser;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** Gemeinsame Regeln für Vorschläge der Bridge und die Ausführung am Proxy. */
public final class VorlagenRegeln {
    private VorlagenRegeln() {}

    /** Die erste Definition eines Namens bleibt maßgeblich, auch wenn sie nicht nutzbar ist. */
    public static List<Konfiguration.Vorlage> eindeutigeVorlagen(List<Konfiguration.Vorlage> vorlagen) {
        Map<String, Konfiguration.Vorlage> namen = new LinkedHashMap<>();
        for (var vorlage : vorlagen) {
            if (vorlage != null && vorlage.grund() != null && !vorlage.grund().isBlank()
                    && vorlage.grund().chars().noneMatch(Character::isWhitespace)) {
                namen.putIfAbsent(vorlage.grund().toLowerCase(Locale.ROOT), vorlage);
            }
        }
        return List.copyOf(namen.values());
    }

    public static boolean nutzbar(Konfiguration.Vorlage vorlage, Predicate<String> recht) {
        String ziel = normiereBefehl(vorlage.befehl());
        String knoten = zielRecht(ziel);
        return knoten != null && recht.test(knoten) && dauerGueltig(vorlage, ziel)
                && (!"ban-ip".equals(ziel) || !permanent(vorlage) || recht.test(Permissions.PUNISH_PERMABANN.node()));
    }

    private static boolean permanent(Konfiguration.Vorlage vorlage) {
        return new TimeParser().parsen(vorlage.dauer())
                instanceof ParseResult.Permanent;
    }

    public static boolean dauerGueltig(Konfiguration.Vorlage vorlage, String ziel) {
        if (!brauchtDauer(ziel)) {
            return true;
        }
        var ergebnis = new TimeParser().parsen(vorlage.dauer());
        return ergebnis instanceof ParseResult.Geltzeit(long millis) && millis > 0
                || ergebnis instanceof ParseResult.Permanent
                && ("freeze".equals(ziel) || "ban-ip".equals(ziel));
    }

    public static String normiereBefehl(String befehl) {
        return befehl == null ? "" : befehl.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean brauchtDauer(String befehl) {
        return switch (befehl) {
            case "ban", "ban-ip", "mute", "mute-ip", "timeout", "timeout-ip", "freeze" -> true;
            default -> false;
        };
    }

    private static String zielRecht(String befehl) {
        return switch (befehl) {
            case "ban" -> Permissions.PUNISH_BAN.node();
            case "ban-ip" -> Permissions.PUNISH_BANIP.node();
            case "permabann" -> Permissions.PUNISH_PERMABANN.node();
            case "mute" -> Permissions.PUNISH_MUTE.node();
            case "mute-ip" -> Permissions.PUNISH_MUTEIP.node();
            case "timeout" -> Permissions.PUNISH_TIMEOUT.node();
            case "timeout-ip" -> Permissions.PUNISH_TIMEOUTIP.node();
            case "freeze" -> Permissions.PUNISH_FREEZE.node();
            case "kick" -> Permissions.PUNISH_KICK.node();
            case "kick-ip" -> Permissions.PUNISH_KICKIP.node();
            case "warn" -> Permissions.PUNISH_WARN.node();
            default -> null;
        };
    }
}

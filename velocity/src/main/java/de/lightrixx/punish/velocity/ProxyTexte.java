package de.lightrixx.punish.velocity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

final class ProxyTexte {

    private static final Logger LOG = LoggerFactory.getLogger(ProxyTexte.class);
    private static final String STANDARD_NACHRICHT = "<red>Eine Nachricht konnte nicht geladen werden.";

    private ProxyTexte() {
    }

    static String nachricht(Map<String, Object> messages, String schluessel) {
        if (!messages.containsKey(schluessel)) {
            String eingebaut = eingebauteNachricht(schluessel);
            if (eingebaut != null) {
                LOG.debug("messages-Key '{}' fehlt in config/messages.yml, nutze eingebauten Standard.", schluessel);
                return eingebaut;
            }
            LOG.warn("Fehlender messages-Key '{}' in config/messages.yml, nutze Fallback-Text.", schluessel);
            return STANDARD_NACHRICHT;
        }
        Object roh = messages.get(schluessel);
        if (roh == null) {
            String eingebaut = eingebauteNachricht(schluessel);
            return eingebaut != null ? eingebaut : STANDARD_NACHRICHT;
        }
        String wert = String.valueOf(roh);
        if (wert.isBlank()) {
            String eingebaut = eingebauteNachricht(schluessel);
            return eingebaut != null ? eingebaut : STANDARD_NACHRICHT;
        }
        return wert;
    }

    private static String eingebauteNachricht(String schluessel) {
        if (schluessel == null) {
            return null;
        }
        String ausJar = Standardtexte.NACHRICHTEN.get(schluessel);
        if (ausJar != null && !ausJar.isBlank()) {
            return ausJar;
        }
        return switch (schluessel) {
            case "scope-unbekannt-warnung" ->
                    "<yellow>Warnung: <white>%scope% <yellow>ist kein bekannter Server – die Strafe wirkt dort ggf. nirgends (Tippfehler?). Bekannt: <white>%bekannt%";
            case "scope-abdeckend-hinweis" ->
                    "<yellow>Hinweis: <white>%spieler% <yellow>ist in einem anderen Scope weiter aktiv (<white>%scope%<yellow>). Nutze den passenden Scope (z. B. --global), siehe /punish-status bzw. /punish-history.";
            case "limit-unterschritten" ->
                    "<red>Die Dauer unterschreitet das Minimum von <white>%min% Minuten<red>. Nutze für kurze Strafen einen Timeout.";
            case "silent-ohne-recht" ->
                    "<yellow>Silent erfordert <white>punish.allow-silent-syntax<yellow> – die Strafe wurde laut ausgeführt.";
            case "alts-syntax" ->
                    "<red>Verwendung: /alts <Spieler|IP> [--global|--server=NAME|--unbekannt]";
            case "alts-kopf" ->
                    "<yellow>Alt-Accounts für <white>%spieler% <yellow>(IP <white>%ip%<yellow>, <white>%anzahl%<yellow>)%ipstatus% <gray>(IP-Heuristik, kein Beweis)";
            case "alts-eintrag" ->
                    "<gray>• <white>%spieler% <gray>| zuletzt: <white>%zuletzt% <gray>| Ban: %banstatus%";
            case "alts-ban-frei" -> "<green>kein Ban";
            case "alts-ban-aktiv" -> "<red>aktiv [%scope%] (noch %rest%)";
            case "alts-ip-frei" -> "";
            case "alts-ip-gebannt" -> " <red>[IP gebannt: %scope%]";
            case "alts-leer" ->
                    "<green>Keine Accounts mit der IP <white>%ip% <green>gefunden.";
            case "punish-version" ->
                    "<gray>PunishSystem <white>%version% <gray>by <white>lightrixx";
            case "punish-help-kopf" -> "<yellow>PunishSystem <gray>by <white>lightrixx <yellow>– Befehle:";
            case "punish-help-eintrag" -> "<gray>• <green>/%befehl% <gray>%nutzung%";
            case "punish-help-leer" -> "<gray>Keine Befehle für deine Rechte verfügbar.";
            case "punish-help-fuss" ->
                    "<gray>PunishSystem by <white>lightrixx <gray>• Tipp: <white>--global <gray>oder <white>--server=lobby <gray>anhängen, Details per TAB. <gray>Weitere Befehle: <white>/chatfilter <gray>(KI), <white>/alts <gray>(Heuristik), <white>/punish-gui<gray>.";
            case "chatfilter-blockiert" ->
                    "<red>Deine Nachricht wurde blockiert (Chatfilter: %quelle%).";
            case "reload-teilweise" ->
                    "<yellow>Die Konfiguration wurde geladen, aber Teile schlugen fehl: <white>%detail% <yellow>Details in der Konsole und /punish-diagnostics.";
            default -> null;
        };
    }

    private static final class Standardtexte {
        private static final Map<String, String> NACHRICHTEN = lesen();

        private static Map<String, String> lesen() {
            try (InputStream in = ProxyTexte.class.getResourceAsStream("/config/messages.yml")) {
                if (in == null) {
                    LOG.warn("config/messages.yml fehlt in der Proxy-JAR.");
                    return Map.of();
                }
                Object geladen = KonfigurationsDateien.safeYaml().load(in);
                if (!(geladen instanceof Map<?, ?> jar) || !(jar.get("messages") instanceof Map<?, ?> texte)) {
                    LOG.warn("Der Abschnitt messages fehlt in config/messages.yml der Proxy-JAR.");
                    return Map.of();
                }
                var ergebnis = new HashMap<String, String>();
                texte.forEach((key, wert) -> {
                    if (key != null && wert != null) {
                        ergebnis.put(String.valueOf(key), String.valueOf(wert));
                    }
                });
                return Map.copyOf(ergebnis);
            } catch (IOException | RuntimeException e) {
                LOG.warn("Standardnachrichten aus der Proxy-JAR konnten nicht geladen werden.", e);
                return Map.of();
            }
        }
    }

    static String standardScreen(String typ) {
        return switch (typ) {
            case "bann" ->
                    "<red>Du wurdest gebannt!<newline><newline><gray>Grund: <white>%grund%<newline><gray>Verbleibend: <white>%verbleibend%<newline><gray>Endet am: <white>%ablauf%<newline><gray>Von: <white>%ausfuehrer%";
            case "bann-permanent" ->
                    "<red>Du wurdest permanent gebannt!<newline><newline><gray>Grund: <white>%grund%<newline><gray>Von: <white>%ausfuehrer%";
            case "bann-auto" ->
                    "<red>Du wurdest automatisch gebannt (Verstoß-Limit erreicht).<newline><newline><gray>Grund: <white>%grund%<newline><gray>Verbleibend: <white>%verbleibend%<newline><gray>Endet am: <white>%ablauf%<newline><gray>Von: <white>%ausfuehrer%";
            case "ip-bann" ->
                    "<red>Deine IP-Adresse ist gebannt!<newline><newline><gray>Grund: <white>%grund%<newline><gray>Verbleibend: <white>%verbleibend%<newline><gray>Endet am: <white>%ablauf%<newline><gray>Von: <white>%ausfuehrer%";
            case "timeout" ->
                    "<yellow>Du befindest dich im Timeout.<newline><newline><gray>Grund: <white>%grund%<newline><gray>Verbleibend: <white>%verbleibend%<newline><gray>Endet am: <white>%ablauf%<newline><gray>Von: <white>%ausfuehrer%";
            case "ip-timeout" ->
                    "<yellow>Deine IP-Adresse befindet sich im Timeout.<newline><newline><gray>Grund: <white>%grund%<newline><gray>Verbleibend: <white>%verbleibend%<newline><gray>Endet am: <white>%ablauf%<newline><gray>Von: <white>%ausfuehrer%";
            case "kick" ->
                    "<red>Du wurdest vom Server gekickt!<newline><newline><gray>Grund: <white>%grund%<newline><gray>Von: <white>%ausfuehrer%";
            case "ip-kick" ->
                    "<red>Deine IP-Adresse wurde vom Server gekickt!<newline><newline><gray>Grund: <white>%grund%<newline><gray>Von: <white>%ausfuehrer%";
            default -> "<red>Zugriff verweigert.";
        };
    }
}

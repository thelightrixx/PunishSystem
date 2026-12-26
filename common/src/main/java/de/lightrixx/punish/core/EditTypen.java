package de.lightrixx.punish.core;

import de.lightrixx.punish.util.TabHinweis;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Gemeinsame Eingaben für die Ausführung am Proxy und die Vorschläge beider Plattformen. */
public final class EditTypen {

    private EditTypen() {
    }

    public static String normalisiereTyp(String roh) {
        if (roh == null || roh.isBlank()) {
            return null;
        }
        return switch (roh.trim().toLowerCase(Locale.ROOT)) {
            case "verstoss", "verstoß", "verstosse", "verstöße", "violation" -> "verstoss";
            case "warn", "warnung", "verwarnung" -> "warn";
            case "note", "notes", "notiz", "notizen", "punish-note" -> "note";
            case "ban", "bann" -> "ban";
            case "mute", "mut" -> "mute";
            case "timeout" -> "timeout";
            case "ban-ip", "banip", "ip-ban", "ipban" -> "ban-ip";
            case "mute-ip", "muteip", "ip-mute", "ipmute" -> "mute-ip";
            case "timeout-ip", "timeoutip", "ip-timeout", "iptimeout" -> "timeout-ip";
            default -> null;
        };
    }

    public static boolean istListenTyp(String typ) {
        return "verstoss".equals(typ) || "warn".equals(typ) || "note".equals(typ);
    }

    public static List<String> felder(String typ, String aktuell, List<String> dauern, boolean permanent) {
        int trenner = aktuell.indexOf('=');
        String key = trenner < 0 ? "" : aktuell.substring(0, trenner).toLowerCase(Locale.ROOT);
        List<String> felder = new ArrayList<>();
        if ("verstoss".equals(typ) && (trenner < 0 || key.equals("level") || key.equals("stufe"))) {
            for (String level : TabHinweis.VERSTOSS_LEVEL_VORSCHLAEGE) {
                felder.add(key.equals("stufe") ? level.replace("level=", "stufe=") : level);
            }
        }
        if (!istListenTyp(typ) && (trenner < 0 || List.of("dauer", "duration", "zeit", "time").contains(key))) {
            String prefix = trenner < 0 ? "dauer=" : key + "=";
            for (String dauer : dauern) {
                felder.add(prefix + dauer);
            }
            if (permanent && ("ban".equals(typ) || "ban-ip".equals(typ))) {
                felder.add(prefix + "perm");
            }
        }
        if (trenner < 0) {
            felder.add("note".equals(typ) ? "text=" : "grund=");
        }
        return felder;
    }
}

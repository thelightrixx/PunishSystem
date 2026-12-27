package de.lightrixx.punish.velocity;

import de.lightrixx.punish.storage.Karten;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Bei einer ungültigen Stufe bleibt die gesamte bisherige Staffel aktiv. */
final class ChatfilterStaffelKonfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(ChatfilterStaffelKonfiguration.class);

    private ChatfilterStaffelKonfiguration() {
    }

    static List<ChatfilterStaffelService.Stufe> lesen(Map<String, Object> chatfilter, long maxMinuten,
                                                     List<ChatfilterStaffelService.Stufe> bisher) {
        if (!chatfilter.containsKey("staffel")) {
            return List.of(new ChatfilterStaffelService.Stufe(5,
                    ChatfilterStaffelService.Aktion.WARN, 0L, null));
        }
        if (!(chatfilter.get("staffel") instanceof List<?> liste)) {
            LOG.warn("chatfilter.staffel muss eine Liste sein. Bisherige Staffel bleibt erhalten.");
            return bisher;
        }
        List<ChatfilterStaffelService.Stufe> ergebnis = new ArrayList<>();
        for (int i = 0; i < liste.size(); i++) {
            try {
                Map<String, Object> eintrag = Karten.abschnitt(liste.get(i));
                if (eintrag == null) {
                    throw new IllegalArgumentException("Listeneintrag muss eine Zuordnung sein.");
                }
                int anzahl = Integer.parseInt(Karten.text(eintrag, "anzahl", "").trim());
                ChatfilterStaffelService.Aktion aktion =
                        ChatfilterStaffelService.parseAktion(Karten.text(eintrag, "aktion", null));
                if (anzahl < 1 || aktion == null) {
                    throw new IllegalArgumentException("anzahl muss positiv sein, aktion muss warn oder mute sein.");
                }
                long dauer = 0L;
                if (aktion == ChatfilterStaffelService.Aktion.MUTE) {
                    dauer = ChatfilterStaffelService.parseDauerMillis(Karten.text(eintrag, "dauer", null), 0L);
                    if (dauer <= 0L) {
                        throw new IllegalArgumentException("Mute braucht eine gültige positive dauer.");
                    }
                    long max = maxMinuten * 60L * 1000L;
                    if (dauer > max) {
                        LOG.warn("chatfilter.staffel[{}]: mute-dauer über mute-max, gedeckelt.", i + 1);
                        dauer = max;
                    }
                }
                ergebnis.add(new ChatfilterStaffelService.Stufe(anzahl, aktion, dauer,
                        Karten.text(eintrag, "grund", null)));
            } catch (IllegalArgumentException e) {
                LOG.warn("chatfilter.staffel[{}] ungültig. Bisherige Staffel bleibt erhalten. {}",
                        i + 1, e instanceof NumberFormatException ? "anzahl muss eine gültige Ganzzahl sein." : e.getMessage());
                return bisher;
            }
        }
        ergebnis.sort(Comparator.comparingInt(ChatfilterStaffelService.Stufe::anzahl));
        return ergebnis.stream().distinct().toList();
    }
}

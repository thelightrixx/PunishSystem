package de.lightrixx.punish.velocity;

import de.lightrixx.punish.chatfilter.FilterKanal;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.service.BroadcastService;
import de.lightrixx.punish.service.MuteService;
import de.lightrixx.punish.service.WarnService;
import de.lightrixx.punish.util.TimeParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

public final class ChatfilterStaffelService {

    private static final Logger LOG = LoggerFactory.getLogger(ChatfilterStaffelService.class);

    private static final int MAX_SPIELER = 10000;
    private static final int MAX_TEXTBREITE = 200;
    private static final String AUSFUEHRER = "Chatfilter";

    public enum Aktion {
        WARN,
        MUTE
    }

    public record Stufe(int anzahl, Aktion aktion, long dauerMillis, String grund) {
        public Stufe {
            if (anzahl < 1) {
                throw new IllegalArgumentException("Die Anzahl muss mindestens 1 sein.");
            }
            Objects.requireNonNull(aktion, "Die Aktion darf nicht null sein.");
            if (aktion == Aktion.MUTE && dauerMillis <= 0) {
                throw new IllegalArgumentException("Mute braucht eine positive Dauer.");
            }
            if (grund == null || grund.isBlank()) {
                grund = "Chatfilter: wiederholte Regelverstöße (%anzahl% Treffer)";
            }
        }
    }

    private record ZaehlTreffer(long id, long zeit) {
    }

    private record Fenster(Deque<ZaehlTreffer> zeiten, Set<Stufe> regeln, Map<Stufe, Long> ausgeloest) {
        synchronized boolean abgelaufen(long jetzt, long fensterMillis) {
            ZaehlTreffer zuletzt = zeiten.peekLast();
            return zuletzt == null || jetzt - zuletzt.zeit() > fensterMillis;
        }

        void setzeUnterschritteneStufenZurueck() {
            ausgeloest.keySet().removeIf(stufe -> stufe.anzahl() > zeiten.size());
        }
    }

    private enum Ergebnis { ERFOLG, ABGELEHNT, FEHLER }

    private final VelocityKonfiguration konfiguration;
    private final WarnService warnService;
    private final MuteService muteService;
    private final BroadcastService broadcastService;
    private final LongSupplier uhr;
    private final ConcurrentHashMap<UUID, Fenster> fenster = new ConcurrentHashMap<>();
    private volatile ModerationsDienst moderation;
    private final java.util.concurrent.atomic.AtomicLong lokalerZaehler = new java.util.concurrent.atomic.AtomicLong();

    public void mitPruefung(ModerationsDienst moderation) {
        this.moderation = Objects.requireNonNull(moderation);
    }

    public void entferneTreffer(UUID uuid, long id) {
        var aktuell = fenster.get(uuid);
        if (aktuell != null) {
            synchronized (aktuell) {
                aktuell.zeiten.removeIf(t -> t.id() == id);
                aktuell.setzeUnterschritteneStufenZurueck();
            }
        }
    }

    public ChatfilterStaffelService(VelocityKonfiguration konfiguration, WarnService warnService,
                                    MuteService muteService, BroadcastService broadcastService) {
        this(konfiguration, warnService, muteService, broadcastService, System::currentTimeMillis);
    }

    ChatfilterStaffelService(VelocityKonfiguration konfiguration, WarnService warnService,
                             MuteService muteService, BroadcastService broadcastService, LongSupplier uhr) {
        this.konfiguration = Objects.requireNonNull(konfiguration, "Die Konfiguration darf nicht null sein.");
        this.warnService = Objects.requireNonNull(warnService, "Der WarnService darf nicht null sein.");
        this.muteService = Objects.requireNonNull(muteService, "Der MuteService darf nicht null sein.");
        this.broadcastService = Objects.requireNonNull(broadcastService, "Der BroadcastService darf nicht null sein.");
        this.uhr = Objects.requireNonNull(uhr, "Die Uhr darf nicht null sein.");
    }

    public void melde(UUID uuid, String name, Protokoll.ChatfilterTreffer treffer) {
        ModerationsDienst pruefung = moderation;
        if (pruefung == null) {
            meldeIntern(uuid, name, treffer);
        } else {
            synchronized (pruefung) {
                meldeIntern(uuid, name, treffer);
            }
        }
    }

    private void meldeIntern(UUID uuid, String name, Protokoll.ChatfilterTreffer treffer) {
        Objects.requireNonNull(uuid, "Die UUID darf nicht null sein.");
        Objects.requireNonNull(treffer, "Der Treffer darf nicht null sein.");
        if (!konfiguration.chatfilterAktiv()) {
            return;
        }
        String spielerName = name == null || name.isBlank() ? treffer.name() : name;
        ModerationsDienst pruefung = moderation;
        long trefferId = pruefung == null ? lokalerZaehler.incrementAndGet()
                : pruefung.treffer(uuid, spielerName, treffer).id();
        if (konfiguration.chatfilterTeamInfo()) {
            sendeTeamInfo(spielerName, treffer);
        }
        if (konfiguration.chatfilterBeobachten() || treffer.beobachtung()) {
            return;
        }
        long fensterMillis;
        List<Stufe> stufen;
        synchronized (konfiguration) {
            fensterMillis = konfiguration.chatfilterFensterMillis();
            stufen = konfiguration.chatfilterStaffel();
        }
        long jetzt = uhr.getAsLong();
        if (fenster.get(uuid) == null) {
            if (stufen.isEmpty()) {
                return;
            }
            raeumeFenster(jetzt, fensterMillis);
        }
        Fenster aktuell = fenster.computeIfAbsent(uuid,
                id -> new Fenster(new ArrayDeque<>(), new HashSet<>(), new HashMap<>()));
        List<Stufe> neu = new ArrayList<>();
        List<Long> belege;
        int anzahl;
        synchronized (aktuell) {
            while (!aktuell.zeiten.isEmpty()
                    && jetzt - aktuell.zeiten.peekFirst().zeit() > fensterMillis) {
                aktuell.zeiten.pollFirst();
            }
            aktuell.setzeUnterschritteneStufenZurueck();
            aktuell.ausgeloest.keySet().retainAll(stufen);
            for (Stufe stufe : stufen) {
                // Regeländerungen dürfen alte Treffer bei bereits überschrittener Schwelle nicht nachbestrafen.
                if (!aktuell.regeln.contains(stufe) && aktuell.zeiten.size() >= stufe.anzahl()) {
                    aktuell.ausgeloest.put(stufe, trefferId);
                }
            }
            aktuell.regeln.clear();
            aktuell.regeln.addAll(stufen);
            if (stufen.isEmpty()) {
                aktuell.zeiten.clear();
                return;
            }
            aktuell.zeiten.addLast(new ZaehlTreffer(trefferId, jetzt));
            anzahl = aktuell.zeiten.size();
            for (Stufe stufe : stufen) {
                if (anzahl >= stufe.anzahl() && aktuell.ausgeloest.putIfAbsent(stufe, trefferId) == null) {
                    neu.add(stufe);
                }
            }
            belege = neu.isEmpty() ? List.of() : aktuell.zeiten.stream().map(ZaehlTreffer::id).toList();
        }
        for (Stufe stufe : neu) {
            if (wendeAn(uuid, spielerName, anzahl, stufe, trefferId, fensterMillis, belege) == Ergebnis.FEHLER) {
                synchronized (aktuell) {
                    aktuell.ausgeloest.remove(stufe, trefferId);
                }
            }
        }
    }

    private void raeumeFenster(long jetzt, long fensterMillis) {
        if (fenster.size() < MAX_SPIELER) {
            return;
        }
        fenster.entrySet().removeIf(e -> e.getValue().abgelaufen(jetzt, fensterMillis));
        while (fenster.size() >= MAX_SPIELER) {
            UUID aeltester = null;
            Fenster aeltestes = null;
            long aeltesterZeit = Long.MAX_VALUE;
            for (var eintrag : fenster.entrySet()) {
                ZaehlTreffer zuletzt;
                synchronized (eintrag.getValue()) {
                    zuletzt = eintrag.getValue().zeiten.peekLast();
                }
                long zeit = zuletzt == null ? Long.MIN_VALUE : zuletzt.zeit();
                if (zeit < aeltesterZeit) {
                    aeltesterZeit = zeit;
                    aeltester = eintrag.getKey();
                    aeltestes = eintrag.getValue();
                }
            }
            if (aeltester == null || !fenster.remove(aeltester, aeltestes)) {
                return;
            }
            LOG.warn("Chatfilter-Fenster hat das Limit {} erreicht – ältestes Fenster ({}) verworfen.",
                    MAX_SPIELER, aeltester);
        }
    }

    int fensterGroesse() {
        return fenster.size();
    }

    private void sendeTeamInfo(String name, Protokoll.ChatfilterTreffer treffer) {
        try {
            boolean klartext;
            try {
                klartext = konfiguration.chatfilterKlartextUbertragen();
            } catch (RuntimeException e) {
                LOG.warn("Klartext-Einstellung nicht lesbar. Die Team-Info enthält nur den Hash.", e);
                klartext = false;
            }
            String text;
            if (klartext) {
                text = treffer.text() == null ? "" : treffer.text().replaceAll("\\s+", " ").trim();
                if (text.length() > MAX_TEXTBREITE) {
                    text = text.substring(0, MAX_TEXTBREITE) + "…";
                }
                if (text.isBlank()) {
                    text = "Hash " + kurzHash(treffer.textHash());
                }
            } else {
                text = "Hash " + kurzHash(treffer.textHash());
            }
            String score = Math.round(treffer.bewertung() * 100.0d) + "%";
            broadcastService.senden(MessageKeys.BROADCAST_CHATFILTER_TREFFER, Map.of(
                    "spieler", name,
                    "quelle", treffer.quelle(),
                    "kanal", FilterKanal.anzeigeFuer(treffer.kanal()),
                    "score", score,
                    "text", text));
        } catch (Exception e) {
            LOG.debug("Chatfilter-Team-Info fehlgeschlagen.", e);
        }
    }

    static String kurzHash(String hash) {
        if (hash == null || hash.isBlank()) {
            return "unbekannt";
        }
        String getrimmt = hash.trim();
        return getrimmt.length() <= 12 ? getrimmt : getrimmt.substring(0, 12);
    }

    private Ergebnis wendeAn(UUID uuid, String name, int anzahl, Stufe stufe, long trefferId,
                              long fensterMillis, List<Long> belege) {
        String grund = stufe.grund().replace("%anzahl%", String.valueOf(anzahl));
        try {
            Map<String, Object> zielDaten = new java.util.LinkedHashMap<>();
            Ergebnis[] ergebnis = {Ergebnis.FEHLER};
            Runnable auftrag = () -> ergebnis[0] = vollziehe(uuid, name, stufe, grund, zielDaten);
            ModerationsDienst pruefung = moderation;
            if (pruefung == null) {
                auftrag.run();
            } else {
                pruefung.bestaetigt(() -> {
                    var ereignisse = pruefung.erfasse(auftrag);
                    if (ergebnis[0] == Ergebnis.ERFOLG) {
                        pruefung.aktion(trefferId, stufe.anzahl(), fensterMillis, belege, zielDaten, ereignisse);
                    }
                    if (!ereignisse.isEmpty()) {
                        var fall = pruefung.erstellen(uuid, name, "Chatfilter-Aktion", AUSFUEHRER);
                        pruefung.eintrag(fall.id(), AUSFUEHRER, "PRUEFUNG", trefferId, "Chatfilter-Treffer #" + trefferId);
                        for (var ereignis : ereignisse) {
                            if (uuid.equals(ereignis.uuid())) {
                                pruefung.historyVerknuepfen(fall.id(), ereignis);
                            }
                        }
                    }
                    return null;
                });
            }
            if (ergebnis[0] == Ergebnis.ERFOLG) {
                LOG.info("Chatfilter-Staffel: {} Treffer für {} -> {} ({}).", anzahl, name, stufe.aktion(), grund);
            }
            return ergebnis[0];
        } catch (Exception e) {
            LOG.warn("Chatfilter-Staffel für {} konnte nicht abgeschlossen werden.", name, e);
            return Ergebnis.FEHLER;
        }
    }

    private Ergebnis vollziehe(UUID uuid, String name, Stufe stufe, String grund, Map<String, Object> zielDaten) {
        if (stufe.aktion() == Aktion.WARN) {
            var warn = warnService.hinzufuegen(uuid, name, grund, AUSFUEHRER);
            if (warn == null) {
                return Ergebnis.FEHLER;
            }
            zielDaten.put("warn-nummer", warn.nummer());
            zielDaten.put("erstellt", warn.erstelltAm());
            return Ergebnis.ERFOLG;
        }
        boolean gemutet = muteService.muten(uuid, name, stufe.dauerMillis(), grund, AUSFUEHRER);
        try {
            var aktiv = muteService.finden(uuid, de.lightrixx.punish.model.ServerScope.unbekannt());
            if (gemutet) {
                aktiv.ifPresent(mute -> zielDaten.put("erstellt", mute.erstelltAm()));
            } else {
                LOG.debug("Chatfilter-Mute für {} {}.", name, aktiv.isPresent() ? "bereits aktiv" : "abgelehnt");
            }
        } catch (Exception e) {
            LOG.warn("Chatfilter-Mute-Stand für {} konnte nicht gelesen werden (ausgeführt={}).", name, gemutet, e);
        }
        // Der Mute-Dienst meldet auch Schutzablehnungen über false. Erneut erst bei neuer Schwellenüberschreitung.
        return gemutet ? Ergebnis.ERFOLG : Ergebnis.ABGELEHNT;
    }

    public static long parseDauerMillis(String roh, long fallback) {
        if (roh == null || roh.isBlank()) {
            return fallback;
        }
        try {
            var geparst = new TimeParser().parsen(roh.trim());
            if (geparst instanceof ParseResult.Geltzeit(long millis)) {
                return millis;
            }
        } catch (Exception e) {
            LOG.debug("Chatfilter-Dauer '{}' ungültig.", roh, e);
        }
        return fallback;
    }

    public static Aktion parseAktion(String roh) {
        if (roh == null) {
            return null;
        }
        try {
            return Aktion.valueOf(roh.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

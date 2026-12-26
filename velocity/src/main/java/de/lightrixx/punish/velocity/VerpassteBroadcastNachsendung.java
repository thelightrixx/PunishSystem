package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.VerpassteNachricht;
import de.lightrixx.punish.service.VerpassteBroadcastTexte;
import de.lightrixx.punish.storage.VerpassteBroadcastsRepository;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class VerpassteBroadcastNachsendung {

    private static final String EMPFANGSRECHT = Permissions.BROADCAST_RECEIVE_ALL.node();
    private static final int MAX_QUITTUNGEN = 65_536;
    private static final Comparator<VerpassteNachricht> REIHENFOLGE =
            Comparator.comparingLong(VerpassteNachricht::zeitstempel).thenComparingLong(VerpassteNachricht::id);

    private static final class LoginFenster {
        private final Player spieler;
        private final long seit;
        private final long bisExklusiv;
        private boolean eingeplant;
        private boolean abgeschlossen;

        private LoginFenster(Player spieler, long seit, long bisExklusiv) {
            this.spieler = spieler;
            this.seit = seit;
            this.bisExklusiv = bisExklusiv;
        }
    }

    private record Dienste(VerpassteBroadcastsRepository ablage, SpielerVerzeichnis verzeichnis) {
    }

    private final ProxyServer proxy;
    private final Logger logger;
    private final VelocityKonfiguration config;
    private final AuftragsPlaner planer;
    private final Object[] sitzungssperren = new Object[64];
    private final ConcurrentHashMap<UUID, LoginFenster> loginBasis = new ConcurrentHashMap<>();
    // Bei unterbrochener Zustellung bleiben nur Zeit und Nummer erhalten, keine Nachrichtentexte.
    private record Fortschritt(long seit, long zeit, long id) {
        boolean offen(VerpassteNachricht nachricht) {
            return nachricht.zeitstempel() > zeit
                    || nachricht.zeitstempel() == zeit && nachricht.id() > id;
        }
    }

    private final Map<UUID, Fortschritt> abbrueche = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Fortschritt> aeltester) {
            return size() > 4096;
        }
    });

    private record Zustellquittung(UUID empfaenger, long zeit, long id) {
        Zustellquittung(UUID empfaenger, VerpassteNachricht ereignis) {
            this(empfaenger, ereignis.zeitstempel(), ereignis.id());
        }
    }

    // Nach einer Verdrängung darf die Nachricht erneut zugestellt werden.
    private final Map<Zustellquittung, Boolean> quittungen = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Zustellquittung, Boolean> aeltester) {
            return size() > MAX_QUITTUNGEN;
        }
    });
    private volatile Dienste dienste;

    VerpassteBroadcastNachsendung(ProxyServer proxy, Logger logger, VelocityKonfiguration config, AuftragsPlaner planer) {
        this.proxy = proxy;
        this.logger = logger;
        this.config = config;
        this.planer = planer;
        Arrays.setAll(sitzungssperren, i -> new Object());
    }

    void setDienste(VerpassteBroadcastsRepository ablage, SpielerVerzeichnis verzeichnis) {
        dienste = new Dienste(ablage, verzeichnis);
    }

    Object sitzungssperre(UUID uuid) {
        return sitzungssperren[Math.floorMod(uuid.hashCode(), sitzungssperren.length)];
    }

    boolean sendeLive(UUID uuid, VerpassteNachricht ereignis, Component nachricht, boolean mitLeerzeile) {
        synchronized (sitzungssperre(uuid)) {
            var spieler = proxy.getPlayer(uuid).orElse(null);
            var fenster = loginBasis.get(uuid);
            if (spieler == null || !spieler.isActive()
                    || (fenster != null && fenster.spieler != spieler)
                    || !VelocitySender.hatRecht(spieler, EMPFANGSRECHT)) {
                return false;
            }
            var quittung = new Zustellquittung(uuid, ereignis);
            if (quittungen.containsKey(quittung)) {
                return false;
            }
            if (mitLeerzeile) {
                spieler.sendMessage(Component.empty());
            }
            spieler.sendMessage(nachricht);
            if (spieler.isActive()) {
                quittungen.put(quittung, Boolean.TRUE);
            }
            spieler.sendMessage(Component.empty());
            return true;
        }
    }

    private static boolean schonNachgesendet(Fortschritt stand, VerpassteNachricht ereignis) {
        return stand != null && !stand.offen(ereignis);
    }

    void merkeLogin(UUID uuid, Player spieler, long seit, long bis) {
        synchronized (sitzungssperre(uuid)) {
            long bisher = Math.min(seit, bis - 1L);
            var abbruch = abbrueche.get(uuid);
            if (abbruch != null) {
                bisher = Math.min(bisher, abbruch.seit());
            }
            var aktuell = dienste;
            if (aktuell != null && aktuell.ablage() != null) {
                try {
                    if (config.verpassteBroadcastsAktiv()) {
                        bisher = aktuell.ablage().cursorInitialisieren(uuid, bisher);
                    }
                } catch (RuntimeException e) {
                    var vorher = loginBasis.get(uuid);
                    if (vorher != null) {
                        bisher = Math.min(bisher, vorher.seit);
                    }
                    if (abbruch == null) {
                        abbrueche.put(uuid, new Fortschritt(bisher, bisher, Long.MAX_VALUE));
                    }
                    logger.warn("Zustellstand für verpasste Broadcasts konnte beim Login nicht gelesen oder gesichert werden.", e);
                }
            }
            loginBasis.put(uuid, new LoginFenster(spieler, bisher, bis));
        }
    }

    boolean entferneLogin(UUID uuid, Player spieler, long jetzt) {
        synchronized (sitzungssperre(uuid)) {
            var fenster = loginBasis.get(uuid);
            if (fenster == null || fenster.spieler != spieler) {
                return false;
            }
            var aktuell = dienste;
            try {
                if (fenster.abgeschlossen && aktuell != null && config.verpassteBroadcastsAktiv()) {
                    schliesseLiveFenster(uuid, aktuell.ablage(), fenster.bisExklusiv - 1L, jetzt - 1L);
                }
            } catch (RuntimeException e) {
                logger.warn("Live-Zeitraum konnte für die Broadcast-Nachsendung nicht abgeschlossen werden.", e);
            } finally {
                loginBasis.remove(uuid, fenster);
            }
            return true;
        }
    }

    private void schliesseLiveFenster(UUID uuid, VerpassteBroadcastsRepository ablage, long basis, long bis) {
        long ab = ablage.cursorFuer(uuid).orElse(basis);
        if (bis <= ab) { return; }
        // Der dauerhafte Zeitcursor darf keine unbestätigte Meldung derselben Millisekunde überspringen.
        long stand = ablage.momentaufnahme().stream()
                .filter(e -> e.zeitstempel() > ab && e.zeitstempel() <= bis)
                .filter(e -> !VerpassteBroadcastsRepository.nurLive(e.typ()))
                .filter(e -> !quittungen.containsKey(new Zustellquittung(uuid, e)))
                .mapToLong(e -> e.zeitstempel() - 1L)
                .min().orElse(bis);
        if (stand > ab) {
            ablage.cursorSetzen(uuid, stand);
        }
    }

    void beiServerbeitritt(UUID uuid, Player spieler) {
        synchronized (sitzungssperre(uuid)) {
            var fenster = loginBasis.get(uuid);
            var aktuell = dienste;
            if (fenster == null || fenster.spieler != spieler || fenster.eingeplant
                    || aktuell == null || aktuell.ablage() == null || aktuell.verzeichnis() == null) {
                return;
            }
            try {
                if (config.verpassteBroadcastsAktiv()) {
                    fenster.eingeplant = true;
                    planer.spaeter(() -> liefereVerpasst(uuid, fenster, aktuell), 20L);
                }
            } catch (RuntimeException e) {
                fenster.eingeplant = false;
                logger.debug("Verpasst-Nachsendung konnte nicht eingeplant werden.", e);
            }
        }
    }

    private void liefereVerpasst(UUID uuid, LoginFenster fenster, Dienste aktuell) {
        synchronized (sitzungssperre(uuid)) {
            try {
                if (!istAktuelleSitzung(uuid, fenster) || !config.verpassteBroadcastsAktiv()) {
                    return;
                }
                var ziel = aktuell.verzeichnis().onlineSpieler(uuid);
                if (ziel.isEmpty()) {
                    return;
                }
                long stand = fenster.bisExklusiv - 1L;
                if (aktuell.verzeichnis().hatRecht(uuid, EMPFANGSRECHT)) {
                    long ab = aktuell.ablage().cursorFuer(uuid).orElse(fenster.seit);
                    var bereitsGesendet = abbrueche.get(uuid);
                    var offen = aktuell.ablage().momentaufnahme().stream()
                            .filter(e -> e.zeitstempel() > ab && e.zeitstempel() <= stand)
                            .filter(e -> !VerpassteBroadcastsRepository.nurLive(e.typ()))
                            .filter(e -> !schonNachgesendet(bereitsGesendet, e))
                            .filter(e -> !quittungen.containsKey(new Zustellquittung(uuid, e)))
                            .sorted(REIHENFOLGE).toList();
                    if (!offen.isEmpty()) {
                        var texte = new VerpassteBroadcastTexte(config, ziel.get(), fenster.spieler::sendMessage);
                        for (int von = 0; von < offen.size(); von += VerpassteBroadcastsRepository.MAX_ABRUF) {
                            int bis = Math.min(offen.size(), von + VerpassteBroadcastsRepository.MAX_ABRUF);
                            if (!darfSenden(uuid, fenster, aktuell)) {
                                return;
                            }
                            texte.beginne(bis - von);
                            for (int index = von; index < bis; index++) {
                                if (!darfSenden(uuid, fenster, aktuell)) {
                                    return;
                                }
                                var nachricht = offen.get(index);
                                texte.nachricht(nachricht);
                                if (!istAktuelleSitzung(uuid, fenster)) {
                                    return;
                                }
                                quittungen.put(new Zustellquittung(uuid, nachricht), Boolean.TRUE);
                                abbrueche.put(uuid, new Fortschritt(ab, nachricht.zeitstempel(), nachricht.id()));
                            }
                            texte.ende();
                        }
                    }
                }
                if (istAktuelleSitzung(uuid, fenster) && config.verpassteBroadcastsAktiv()) {
                    aktuell.ablage().cursorSetzen(uuid, stand);
                    abbrueche.remove(uuid);
                    fenster.abgeschlossen = true;
                }
            } catch (RuntimeException e) {
                logger.warn("Nachsendung verpasster Broadcasts wurde unterbrochen.", e);
            }
        }
    }

    private boolean darfSenden(UUID uuid, LoginFenster fenster, Dienste aktuell) {
        return istAktuelleSitzung(uuid, fenster) && config.verpassteBroadcastsAktiv()
                && aktuell.verzeichnis().hatRecht(uuid, EMPFANGSRECHT);
    }

    private boolean istAktuelleSitzung(UUID uuid, LoginFenster fenster) {
        return loginBasis.get(uuid) == fenster && proxy.getPlayer(uuid).orElse(null) == fenster.spieler;
    }
}

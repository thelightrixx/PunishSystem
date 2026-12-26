package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.StrafSyncProtokoll;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/** Ein Schreiber je Kanal. Nur die Veröffentlichung sperrt die Durchsetzungsleser. */
final class StrafAbgleich {
    private static final List<Integer> ARTEN = List.of(Protokoll.MUTE_SYNC, Protokoll.IP_MUTE_SYNC,
            Protokoll.BAN_SYNC, Protokoll.TIMEOUT_SYNC, Protokoll.FREEZE_SYNC);

    private final MuteCache mutes;
    private final IpMuteCache ips;
    private final BanCache banns;
    private final TimeoutCache timeouts;
    private final FreezeCache freezes;
    private final int letzteArt;
    private boolean modern;
    private boolean altAbgebrochen;
    private long hoechsteGeneration;
    private long generation;
    private int teile;
    private int index;
    private int art;
    private int anzahl;
    private long bytes;
    private long sequenz;
    private boolean nachholen = true;

    StrafAbgleich(MuteCache mutes, IpMuteCache ips, BanCache banns, TimeoutCache timeouts, FreezeCache freezes) {
        this.mutes = mutes;
        this.ips = ips == null ? new IpMuteCache() : ips;
        this.banns = banns == null ? new BanCache() : banns;
        this.timeouts = timeouts == null ? new TimeoutCache() : timeouts;
        this.freezes = freezes == null ? new FreezeCache() : freezes;
        letzteArt = freezes != null ? 4 : timeouts != null ? 3 : banns != null ? 2 : ips != null ? 1 : 0;
    }

    synchronized boolean noetig() {
        return nachholen || !mutes.istJeSynchronisiert() || !ips.istJeSynchronisiert()
                || !banns.istJeSynchronisiert() || !timeouts.istJeSynchronisiert() || !freezes.istJeSynchronisiert();
    }

    synchronized void neueSitzung() {
        verwerfen();
        altAbgebrochen = false;
        modern = false;
        hoechsteGeneration = 0;
    }

    synchronized void bestaetige(boolean snapshot) {
        if (snapshot && !modern) {
            verwerfen();
            modern = true;
        }
    }

    private void verwerfen() {
        nachholen = true;
        generation = 0;
        mutes.syncVerwerfen();
        ips.syncVerwerfen();
        banns.syncVerwerfen();
        timeouts.syncVerwerfen();
        freezes.syncVerwerfen();
    }

    private void starten(long nummer, int erwartet) {
        verwerfen();
        altAbgebrochen = false;
        generation = nummer;
        teile = erwartet;
        index = 0;
        art = -1;
        anzahl = 0;
        bytes = 0;
        mutes.syncBeginn(nummer);
        ips.syncBeginn(nummer);
        banns.syncBeginn(nummer);
        timeouts.syncBeginn(nummer);
        freezes.syncBeginn(nummer);
    }

    private void uebernehmen() {
        // Der Listener liest BAN/TIMEOUT bzw. FREEZE/MUTE/IP_MUTE unter demselben Monitor.
        synchronized (mutes) {
            ips.syncEnde(generation);
            banns.syncEnde(generation);
            timeouts.syncEnde(generation);
            freezes.syncEnde(generation);
            mutes.syncEnde(generation);
            generation = 0;
            nachholen = false;
        }
    }

    /** Nur ein vollständig angewandter moderner Snapshot erhält eine Quittung. */
    synchronized long empfange(Protokoll.Paket paket, long seq) throws IOException {
        var in = paket.nutzdaten();
        int typ = paket.typ();
        try {
            if (typ == StrafSyncProtokoll.BEGINN) {
                var start = StrafSyncProtokoll.leseStart(in);
                if (!modern || start.generation() <= hoechsteGeneration) {
                    return 0;
                }
                hoechsteGeneration = start.generation();
                starten(start.generation(), start.teile());
            } else if (typ == StrafSyncProtokoll.TEIL) {
                budget(in.available() + 1);
                var teil = StrafSyncProtokoll.leseTeil(in);
                pruefe(modern && generation == teil.generation() && teil.index() == index && index < teile);
                sammle(teil.paket());
                index++;
            } else if (typ == StrafSyncProtokoll.ENDE) {
                long ende = StrafSyncProtokoll.leseMarkierung(in);
                pruefe(modern && generation == ende && index == teile && art == ARTEN.size() - 1
                        && in.available() == 0);
                uebernehmen();
                return ende;
            } else if (typ == Protokoll.SYNC_BEGIN) {
                pruefe(!modern);
                starten(Protokoll.leseSyncGeneration(in), -1);
            } else if (typ == Protokoll.SYNC_END) {
                long ende = Protokoll.leseSyncGeneration(in);
                if (modern || generation == 0 || generation != ende || teile != -1) {
                    return 0;
                }
                pruefe(seq == sequenz + 1 && in.available() == 0);
                uebernehmen();
            } else if (ARTEN.contains(typ)) {
                // Alte Proxys senden fünf aufeinanderfolgende Listen ohne eigenen Rahmen.
                pruefe(!modern);
                if (typ == Protokoll.MUTE_SYNC) {
                    starten(seq, 0);
                } else {
                    pruefe(generation != 0 && teile == 0 && seq == sequenz + 1);
                }
                budget(in.available() + 1);
                sammle(paket);
                if (art == letzteArt) {
                    uebernehmen();
                }
            } else {
                if (altAbgebrochen && istSetzen(typ)) {
                    return 0;
                }
                if (generation != 0) {
                    if (teile == -1 && istSetzen(typ)) {
                        pruefe(seq == sequenz + 1);
                        budget(in.available() + 1);
                    } else {
                        // Ein unabhängiges Delta nach einem abgebrochenen Snapshot gilt sofort.
                        verwerfen();
                    }
                }
                delta(paket);
            }
            pruefe(in.available() == 0);
            sequenz = seq;
            return 0;
        } catch (IOException | RuntimeException e) {
            altAbgebrochen |= generation != 0 && teile == -1;
            verwerfen();
            throw e;
        }
    }

    private void budget(int groesse) throws IOException {
        bytes += groesse;
        pruefe(bytes <= StrafSyncProtokoll.MAX_SNAPSHOT_BYTES);
    }

    private static void pruefe(boolean gueltig) throws IOException {
        if (!gueltig) {
            throw new IOException("Unvollständige oder ungültige Strafgeneration.");
        }
    }

    private void sammle(Protokoll.Paket paket) throws IOException {
        int naechste = ARTEN.indexOf(paket.typ());
        pruefe(naechste >= 0 && (naechste == art + 1 || modern && naechste == art));
        if (naechste != art) {
            art = naechste;
            anzahl = 0;
        }
        var in = paket.nutzdaten();
        switch (paket.typ()) {
            case Protokoll.MUTE_SYNC -> einfuegen(Protokoll.leseMuteSync(in), mutes::setze);
            case Protokoll.IP_MUTE_SYNC -> einfuegen(Protokoll.leseIpMuteSync(in), ips::setze);
            case Protokoll.BAN_SYNC -> einfuegen(Protokoll.leseBanSync(in), banns::setze);
            case Protokoll.TIMEOUT_SYNC -> einfuegen(Protokoll.leseTimeoutSync(in), timeouts::setze);
            case Protokoll.FREEZE_SYNC -> einfuegen(Protokoll.leseFreezeSync(in), freezes::setze);
            default -> throw new IOException("Ungültige Strafart.");
        }
        pruefe(in.available() == 0);
    }

    private <T> void einfuegen(List<T> liste, Consumer<T> setze) throws IOException {
        anzahl += liste.size();
        pruefe(anzahl <= StrafSyncProtokoll.MAX_EINTRAEGE_JE_ART);
        liste.forEach(setze);
    }

    private static boolean istSetzen(int typ) {
        return switch (typ) {
            case Protokoll.MUTE_SETZEN, Protokoll.IP_MUTE_SETZEN, Protokoll.BAN_SETZEN,
                    Protokoll.TIMEOUT_SETZEN, Protokoll.FREEZE_SETZEN -> true;
            default -> false;
        };
    }

    private void delta(Protokoll.Paket paket) throws IOException {
        var in = paket.nutzdaten();
        switch (paket.typ()) {
            case Protokoll.MUTE_SETZEN -> mutes.setze(Protokoll.leseMute(in));
            case Protokoll.IP_MUTE_SETZEN -> ips.setze(Protokoll.leseIpMute(in));
            case Protokoll.BAN_SETZEN -> banns.setze(Protokoll.leseBan(in));
            case Protokoll.TIMEOUT_SETZEN -> timeouts.setze(Protokoll.leseTimeout(in));
            case Protokoll.FREEZE_SETZEN -> freezes.setze(Protokoll.leseFreeze(in));
            case Protokoll.MUTE_ENTFERNEN -> mutes.entferne(Protokoll.leseUuidListe(in));
            case Protokoll.IP_MUTE_ENTFERNEN -> ips.entferne(Protokoll.leseIpListe(in));
            case Protokoll.BAN_ENTFERNEN -> banns.entferne(Protokoll.leseUuidListe(in));
            case Protokoll.TIMEOUT_ENTFERNEN -> timeouts.entferne(Protokoll.leseUuidListe(in));
            case Protokoll.FREEZE_ENTFERNEN -> freezes.entferne(Protokoll.leseUuidListe(in));
            default -> throw new IOException("Ungültiges Strafdelta.");
        }
    }
}

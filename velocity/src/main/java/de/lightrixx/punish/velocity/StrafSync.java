package de.lightrixx.punish.velocity;

import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.FreezeRecord;
import de.lightrixx.punish.model.IpMuteRecord;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.model.TimeoutRecord;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.FreezeRepository;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.MuteRepository;
import de.lightrixx.punish.storage.TimeoutRepository;

import java.util.ArrayList;
import java.util.List;

/** Alle Teile eines Abgleichs werten den Ablauf zum selben Zeitpunkt aus. */
final class StrafSync {
    private StrafSync() {
    }

    static List<Protokoll.BanEintrag> aktiveBanns(BanRepository repo, long jetzt) {
        List<Protokoll.BanEintrag> eintraege = new ArrayList<>();
        if (repo == null) {
            return eintraege;
        }
        try {
            for (BanRecord record : repo.alle()) {
                if (record != null && record.istAktiv(jetzt)) {
                    long ablauf = record.ablaufAm() == null ? Long.MAX_VALUE : record.ablaufAm();
                    eintraege.add(new Protokoll.BanEintrag(record.spielerUuid(), record.spielerName(),
                            record.grund(), record.ausfuehrer(), record.erstelltAm(),
                            ablauf, record.scope().speicherwert()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Aktive Banns konnten nicht gelesen werden.", e);
        }
        return eintraege;
    }

    static List<Protokoll.TimeoutEintrag> aktiveTimeouts(TimeoutRepository repo, long jetzt) {
        List<Protokoll.TimeoutEintrag> eintraege = new ArrayList<>();
        if (repo == null) {
            return eintraege;
        }
        try {
            for (TimeoutRecord record : repo.alle()) {
                if (record != null && record.istAktiv(jetzt)) {
                    eintraege.add(new Protokoll.TimeoutEintrag(record.spielerUuid(), record.spielerName(),
                            record.grund(), record.ausfuehrer(), record.erstelltAm(),
                            record.ablaufAm(), record.scope().speicherwert()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Aktive Timeouts konnten nicht gelesen werden.", e);
        }
        return eintraege;
    }

    static List<Protokoll.FreezeEintrag> aktiveFreezes(FreezeRepository repo, long jetzt) {
        List<Protokoll.FreezeEintrag> eintraege = new ArrayList<>();
        if (repo == null) {
            return eintraege;
        }
        try {
            for (FreezeRecord record : repo.alle()) {
                if (record != null && record.istAktiv(jetzt)) {
                    eintraege.add(new Protokoll.FreezeEintrag(record.spielerUuid(), record.spielerName(),
                            record.grund(), record.ausfuehrer(), record.erstelltAm(),
                            record.ablaufAm(), record.scope().speicherwert()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Aktive Freezes konnten nicht gelesen werden.", e);
        }
        return eintraege;
    }

    static List<Protokoll.MuteEintrag> aktiveMutes(MuteRepository repo, long jetzt) {
        List<Protokoll.MuteEintrag> eintraege = new ArrayList<>();
        try {
            for (MuteRecord record : repo.alle()) {
                if (record != null && record.istAktiv(jetzt)) {
                    eintraege.add(new Protokoll.MuteEintrag(record.spielerUuid(), record.spielerName(),
                            record.grund(), record.ausfuehrer(), record.erstelltAm(),
                            record.ablaufAm(), record.scope().speicherwert()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Aktive Mutes konnten nicht gelesen werden.", e);
        }
        return eintraege;
    }

    static List<Protokoll.IpMuteEintrag> aktiveIpMutes(IpMuteRepository repo, long jetzt) {
        List<Protokoll.IpMuteEintrag> eintraege = new ArrayList<>();
        if (repo == null) {
            return eintraege;
        }
        try {
            for (IpMuteRecord record : repo.alle()) {
                if (record != null && record.istAktiv(jetzt)) {
                    eintraege.add(new Protokoll.IpMuteEintrag(record.ip(),
                            record.grund(), record.ausfuehrer(), record.erstelltAm(),
                            record.ablaufAm(), record.scope().speicherwert()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Aktive IP-Mutes konnten nicht gelesen werden.", e);
        }
        return eintraege;
    }
}

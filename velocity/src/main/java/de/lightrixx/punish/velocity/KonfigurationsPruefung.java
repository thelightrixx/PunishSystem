package de.lightrixx.punish.velocity;

import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.storage.Karten;
import de.lightrixx.punish.util.TimeParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/** Meldet beim Laden ungültige Einzelwerte, für die ein Ersatzwert verfügbar ist. */
final class KonfigurationsPruefung {

    private static final Logger LOG = LoggerFactory.getLogger(KonfigurationsPruefung.class);
    private final VelocityKonfiguration werte;

    KonfigurationsPruefung(VelocityKonfiguration werte) {
        this.werte = werte;
    }

    void validiere() {
        String fehlmeldungslink = werte.holeText("vpn-schutz", "fehlmeldungslink", "").trim();
        if (!fehlmeldungslink.isEmpty() && werte.vpnSchutzFehlmeldungslink().isEmpty()) {
            LOG.warn("vpn-schutz.fehlmeldungslink ist ungültig. Erwartet wird eine absolute HTTPS-URL ohne Zugangsdaten.");
        }
        validiereVerstoesse();
        validiereWarnungen();
        werte.anzeigeZone();
        int seite = werte.holeInt("history", "eintraege-pro-seite", 10);
        if (seite < 1 || seite > 100) {
            LOG.warn("history.eintraege-pro-seite außerhalb 1-100, Wert wird auf 1-100 begrenzt (config/general.yml).");
        }
        validiereLimits();
        validiereReports();
    }

    private void validiereVerstoesse() {
        if (werte.holeInt("verstoesse", "max-punkte", 6) < 1) {
            LOG.warn("verstoesse.max-punkte < 1 ist ungültig, nutze 1 als Minimum (config/general.yml).");
        }
        String autoDauer = werte.holeText("verstoesse", "auto-bann-dauer", "7d");
        try {
            var geparst = new TimeParser().parsen(autoDauer);
            if (!(geparst instanceof ParseResult.Geltzeit)
                    && !(geparst instanceof ParseResult.Permanent)) {
                LOG.warn("verstoesse.auto-bann-dauer '{}' ist ungültig, nutze 7d-Fallback (config/general.yml).", autoDauer);
            }
        } catch (RuntimeException e) {
            LOG.warn("verstoesse.auto-bann-dauer '{}' ist ungültig, nutze 7d-Fallback (config/general.yml).", autoDauer, e);
        }
        if (VerstossStufe.parse(werte.holeText("verstoesse", "default-stufe", "medium")).isEmpty()) {
            LOG.warn("verstoesse.default-stufe '{}' ist ungültig (erlaubt: low, medium, high), nutze medium (config/general.yml).",
                    werte.holeText("verstoesse", "default-stufe", "?"));
        }
        for (VerstossStufe stufe : VerstossStufe.values()) {
            Map<String, Object> stufen = Karten.abschnitt(werte.abschnitt("verstoesse"), "stufen");
            Map<String, Object> eintrag = stufen == null
                    ? null : Karten.abschnitt(stufen, stufe.schluessel());
            String dauer = eintrag == null
                    ? stufe.standardDauerText() : Karten.text(eintrag, "dauer", stufe.standardDauerText());
            try {
                var geparst = new TimeParser().parsen(
                        dauer == null ? "" : dauer.trim());
                if (!(geparst instanceof ParseResult.Geltzeit)) {
                    LOG.warn("verstoesse.stufen.{}.dauer '{}' ist ungültig (erlaubt: Dauer wie 30d, kein perm), "
                            + "nutze {} (config/general.yml).", stufe.schluessel(), dauer, stufe.standardDauerText());
                }
            } catch (RuntimeException e) {
                LOG.warn("verstoesse.stufen.{}.dauer '{}' ist ungültig, nutze {} (config/general.yml).",
                        stufe.schluessel(), dauer, stufe.standardDauerText(), e);
            }
        }
    }

    private void validiereWarnungen() {
        try {
            Map<String, Object> eskalation = Karten.abschnitt(werte.abschnitt("warns"), "eskalation");
            if (eskalation != null && eskalation.containsKey("schwellen")) {
                List<?> roh = Karten.liste(eskalation, "schwellen");
                Map<Integer, VerstossStufe> normiert = Konfiguration.normiereWarnSchwellen(roh);
                if (!roh.isEmpty() && normiert.isEmpty()) {
                    LOG.warn("warns.eskalation.schwellen enthält keine gültige Schwelle "
                            + "(erwartet Liste wie '- { ab: 3, stufe: low }'), Eskalation löst nie aus (config/general.yml).");
                } else if (normiert.size() < roh.size()) {
                    LOG.warn("warns.eskalation.schwellen: {} von {} Einträgen ungültig (übersprungen) (config/general.yml).",
                            roh.size() - normiert.size(), roh.size());
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("warns.eskalation konnte nicht validiert werden (config/general.yml).", e);
        }
    }

    private void validiereLimits() {
        validiereLimit("timeout-max-minuten", werte.timeoutMaxMinuten(), 1440L);
        validiereLimit("mute-max-minuten", werte.muteMaxMinuten(), 43200L);
        validiereLimit("ban-max-minuten", werte.banMaxMinuten(), 525600L);
        Object freezeRoh = werte.holeRoh("limits", "freeze-max-minuten");
        if (freezeRoh != null) {
            try {
                long freezeWert = Karten.zahl(werte.abschnitt("limits"), "freeze-max-minuten", 43200L);
                if (freezeWert <= 0) {
                    LOG.warn("limits.freeze-max-minuten ({}): ungültig, es gilt mute-max-minuten "
                            + "als Fallback (config/general.yml).", freezeWert);
                }
            } catch (RuntimeException e) {
                LOG.debug("Freeze-Limit-Validierung übersprungen.", e);
            }
        }
        Object banMinRoh = werte.holeRoh("limits", "ban-min-minuten");
        if (banMinRoh != null) {
            try {
                long banMinWert = Karten.zahl(werte.abschnitt("limits"), "ban-min-minuten", 1440L);
                if (banMinWert <= 0) {
                    LOG.warn("limits.ban-min-minuten ({}): ungültig, es gilt timeout-max-minuten "
                            + "als Ban-Min (config/general.yml).", banMinWert);
                }
            } catch (RuntimeException e) {
                LOG.debug("Ban-Min-Validierung übersprungen.", e);
            }
        }
        if (werte.ipGeteiltWarnAb() > werte.ipGeteiltBlockAb()) {
            LOG.warn("limits.ip-geteilt-warn-ab ({}) liegt über limits.ip-geteilt-block-ab ({}) (config/general.yml).",
                    werte.ipGeteiltWarnAb(), werte.ipGeteiltBlockAb());
        }
    }

    private void validiereLimit(String schluessel, long effektiv, long standard) {
        Object roh = werte.holeRoh("limits", schluessel);
        if (roh != null && effektiv == standard) {
            try {
                long gewuenscht = Karten.zahl(werte.abschnitt("limits"), schluessel, standard);
                if (gewuenscht != standard) {
                    LOG.warn("limits.{} ({}) ungültig, nutze {} (config/general.yml).",
                            schluessel, gewuenscht, standard);
                }
            } catch (RuntimeException e) {
                LOG.debug("Limit-Validierung für {} übersprungen.", schluessel, e);
            }
        }
    }

    private void validiereReports() {
        long cooldown = werte.holeLang("reports", "cooldown-sekunden", 60L);
        if (cooldown < 0) {
            LOG.warn("reports.cooldown-sekunden < 0, nutze 0 (config/general.yml).");
        }
        int maxOffen = werte.holeInt("reports", "max-offen-pro-reporter", 3);
        if (maxOffen < 1) {
            LOG.warn("reports.max-offen-pro-reporter < 1, nutze 1 (config/general.yml).");
        }
        long duplikat = werte.holeLang("reports", "duplikat-sperre-minuten", 10L);
        if (duplikat < 0) {
            LOG.warn("reports.duplikat-sperre-minuten < 0, nutze 0 (config/general.yml).");
        }
    }
}

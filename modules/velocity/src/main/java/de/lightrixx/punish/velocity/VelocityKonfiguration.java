package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.RangBuendel;
import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.storage.DateiSicherung;
import de.lightrixx.punish.storage.Karten;
import de.lightrixx.punish.storage.mysql.MysqlKonfiguration;
import de.lightrixx.punish.storage.mysql.SpeicherTyp;
import de.lightrixx.punish.util.TimeParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class VelocityKonfiguration implements Konfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(VelocityKonfiguration.class);
    private static final String STANDARD_PREFIX = "<dark_gray>[<red>PunishSystem<dark_gray>]";
    private static final String STANDARD_GRUND = "Regelverstoß";

    private final ProxyServer proxy;
    private final KonfigurationsDateien dateien;
    private final File generalDatei;
    private final VorschlagsKonfiguration vorschlaege = new VorschlagsKonfiguration(() -> abschnitt("vorschlaege"));
    private volatile Map<String, Object> konfiguration = Map.of();
    private volatile String letzterLadefehler = "";
    private volatile long generation;
    private List<ChatfilterStaffelService.Stufe> chatfilterStaffel = List.of();

    long generation() { return generation; }

    public VelocityKonfiguration(ProxyServer proxy, File datenOrdner) {
        this.proxy = Objects.requireNonNull(proxy, "Der Proxy darf nicht null sein.");
        this.dateien = new KonfigurationsDateien(datenOrdner);
        this.generalDatei = new File(new File(datenOrdner, "config"), "general.yml");
    }

    private VelocityKonfiguration(VelocityKonfiguration basis, Map<String, Object> kandidat) {
        this.proxy = basis.proxy;
        this.dateien = basis.dateien;
        this.generalDatei = basis.generalDatei;
        this.konfiguration = kandidat;
    }

    public void sicherstellen() {
        dateien.sicherstellen();
    }

    public synchronized void laden() {
        try {
            migriereLegacyFallsNoetig();
        } catch (RuntimeException e) {
            throw new IllegalStateException("Konfiguration wegen fehlgeschlagener Legacy-Migration nicht geladen.", e);
        }
        try {
            sicherstellen();
        } catch (RuntimeException e) {
            LOG.warn("Standard-Config konnte nicht sichergestellt werden.", e);
        }
        List<String> korrupt = new ArrayList<>();
        Map<String, Object> zusammen = dateien.laden(korrupt);
        Map<String, Object> speicher = Karten.abschnitt(zusammen, "speicher");
        if (speicher == null || !SpeicherEinstellungen.gueltigerTyp(speicher.get("typ"))) {
            korrupt.add("general.yml (speicher.typ muss mysql oder yaml sein)");
        }
        try {
            VpnBlocklistenDienst.pruefeKonfiguration(new VelocityKonfiguration(this, zusammen));
        } catch (IllegalArgumentException e) {
            korrupt.add("general.yml (vpn-schutz, bitte Modus, Quellen und Freigaben prüfen)");
        }
        if (!korrupt.isEmpty()) {
            letzterLadefehler = String.join(", ", korrupt);
            LOG.error("Konfiguration nicht übernommen. Bitte diese Dateien prüfen und erneut laden: {}", letzterLadefehler);
            return;
        }
        letzterLadefehler = "";
        this.konfiguration = zusammen;
        chatfilterStaffel = ChatfilterStaffelKonfiguration.lesen(abschnitt("chatfilter"), muteMaxMinuten(), chatfilterStaffel);
        try {
            RangBuendel.ladenAusAbschnitt(Karten.abschnitt(zusammen, "rang-buendel"));
        } catch (RuntimeException e) {
            LOG.warn("Rang-Bündel konnten nicht geladen werden (nur direkte Rechte aktiv).", e);
        }
        try {
            RangBuendel.ladenGewichteAusAbschnitt(Karten.abschnitt(zusammen, "rang-gewicht"));
        } catch (RuntimeException e) {
            LOG.debug("Rang-Gewichte konnten nicht geladen werden, nutze Standards.", e);
        }
        pruefeConfigVersion();
        new KonfigurationsPruefung(this).validiere();
        generation++;
        LOG.info("Die Konfiguration wurde geladen (config/general.yml, messages.yml, screens.yml, broadcasts.yml).");
    }

    public String letzterLadefehler() {
        return letzterLadefehler;
    }

    void migriereLegacyFallsNoetig() {
        dateien.migriereLegacyFallsNoetig();
    }

    @Override
    public String configVersion() {
        try {
            Object roh = konfiguration.get("config-version");
            if (roh == null || String.valueOf(roh).isBlank()) {
                return Konfiguration.AKTUELLE_CONFIG_VERSION;
            }
            return String.valueOf(roh).trim();
        } catch (RuntimeException e) {
            LOG.warn("Konfigurationsversion nicht lesbar. Verwende die aktuelle Version.", e);
            return Konfiguration.AKTUELLE_CONFIG_VERSION;
        }
    }

    void pruefeConfigVersion() {
        try {
            Object roh = konfiguration.get("config-version");
            if (roh == null || String.valueOf(roh).isBlank()) {
                return;
            }
            String config = String.valueOf(roh).trim();
            if (Konfiguration.istDowngrade(config)) {
                LOG.warn("Downgrade-Warnung: config-version {} ist neuer als diese Jar ({}). "
                                + "Neue Optionen werden ignoriert, kein Startabbruch. Für volle Funktion updaten.",
                        config, Konfiguration.AKTUELLE_CONFIG_VERSION);
            }
        } catch (RuntimeException e) {
            LOG.debug("Config-Versionscheck übersprungen.", e);
        }
    }

    Map<String, Object> abschnitt(String name) {
        Map<String, Object> abschnitt = Karten.abschnitt(konfiguration, name);
        return abschnitt == null ? Map.of() : abschnitt;
    }

    String holeText(String abschnitt, String schluessel, String standard) {
        return Karten.text(abschnitt(abschnitt), schluessel, standard);
    }

    int holeInt(String abschnitt, String schluessel, int standard) {
        long wert = Karten.zahl(abschnitt(abschnitt), schluessel, standard);
        return intImBereich(wert, standard, abschnitt + "." + schluessel);
    }

    private static int intImBereich(long wert, int standard, String pfad) {
        if (wert > Integer.MAX_VALUE || wert < Integer.MIN_VALUE) {
            LOG.warn("{} ist außerhalb des int-Bereichs ({}), nutze {}.", pfad, wert, standard);
            return standard;
        }
        return (int) wert;
    }

    long holeLang(String abschnitt, String schluessel, long standard) {
        return Karten.zahl(abschnitt(abschnitt), schluessel, standard);
    }

    private List<String> holeListe(String abschnitt, String schluessel) {
        List<String> ergebnis = new ArrayList<>();
        for (Object roh : Karten.liste(abschnitt(abschnitt), schluessel)) {
            if (roh != null && !String.valueOf(roh).isBlank()) {
                ergebnis.add(String.valueOf(roh));
            }
        }
        return ergebnis;
    }

    Object holeRoh(String abschnitt, String schluessel) {
        return abschnitt(abschnitt).get(schluessel);
    }

    @Override
    public boolean befehleUeberschreiben() {
        return Karten.wahr(abschnitt("befehle"), "ueberschreiben", true);
    }

    public boolean chatfilterAktiv() {
        return Karten.wahr(abschnitt("chatfilter"), "aktiv", false);
    }

    public boolean chatfilterTeamInfo() {
        return Karten.wahr(abschnitt("chatfilter"), "team-info", false);
    }

    public boolean chatfilterBeobachten() {
        return Karten.wahr(abschnitt("chatfilter"), "beobachten", false);
    }

    public int chatfilterPruefungAufbewahrungTage() {
        return (int) Math.clamp(Karten.zahl(abschnitt("chatfilter"), "pruefung-aufbewahrung-tage", 7), 1, 365);
    }

    Map<String, Object> moderationsAbschnitt(String schluessel) {
        // Map.copyOf verbietet Nullwerte; einzelne leere YAML-Schlüssel ("aktiv:")
        // sind aber gültig und werden von den Karten-Helfern als Standard gelesen.
        return Collections.unmodifiableMap(
                new LinkedHashMap<>(abschnitt(schluessel)));
    }

    @Override
    public List<String> strafkatalogRegeln() {
        return Strafkatalog.lesen(moderationsAbschnitt("strafkatalog")).keySet().stream().sorted().toList();
    }

    public boolean chatfilterKlartextUbertragen() {
        return Karten.wahr(abschnitt("chatfilter"), "klartext-uebertragen", true);
    }

    public boolean chatfilterModellSync() {
        return Karten.wahr(abschnitt("chatfilter"), "modell-sync", true);
    }

    public boolean chatfilterAutoDownload() {
        return Karten.wahr(abschnitt("chatfilter"), "auto-download", true);
    }

    public String chatfilterModellUrl() {
        return Karten.text(abschnitt("chatfilter"), "modell-url", "");
    }

    public boolean vpnSchutzAktiv() {
        return Karten.wahr(abschnitt("vpn-schutz"), "aktiv", true);
    }

    public String vpnSchutzModus() {
        return Karten.text(abschnitt("vpn-schutz"), "modus", "streng").trim().toLowerCase(Locale.ROOT);
    }

    public List<String> vpnSchutzRoutingQuellen() {
        return textListe(Karten.liste(abschnitt("vpn-schutz"), "routing-quellen"));
    }

    public boolean vpnSchutzTeamMeldungen() {
        return Karten.wahr(abschnitt("vpn-schutz"), "team-meldungen", true);
    }

    public Optional<String> vpnSchutzFehlmeldungslink() {
        return pruefeVpnFehlmeldungslink(holeText("vpn-schutz", "fehlmeldungslink", "").trim());
    }

    private static Optional<String> pruefeVpnFehlmeldungslink(String link) {
        try {
            URI uri = new URI(link);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getPort() <= 65535) {
                return Optional.of(link);
            }
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    public long vpnSchutzMeldungsCooldownSekunden() {
        return Math.clamp(holeLang("vpn-schutz", "meldungs-cooldown-sekunden", 60L), 1L, 3600L);
    }

    public long vpnSchutzIntervallMinuten() {
        return Math.clamp(holeLang("vpn-schutz", "intervall-minuten", 360L), 5L, 10080L);
    }

    public List<String> vpnSchutzQuellen() {
        var vpn = abschnitt("vpn-schutz");
        if (!Karten.hat(vpn, "quellen")) {
            return VpnBlocklistenDienst.STANDARD_QUELLEN;
        }
        return textListe(Karten.liste(vpn, "quellen"));
    }

    public List<String> vpnSchutzFreigaben() {
        return textListe(Karten.liste(abschnitt("vpn-schutz"), "freigaben"));
    }

    /**
     * Leere YAML-Listeneinträge ("-") werden zu null. Ohne Filter würde daraus
     * der Text "null" und der VPN-Schutz beim Start vollständig deaktiviert.
     */
    private static List<String> textListe(List<?> roh) {
        List<String> ergebnis = new ArrayList<>();
        for (Object eintrag : roh) {
            if (eintrag != null && !String.valueOf(eintrag).isBlank()) {
                ergebnis.add(String.valueOf(eintrag).trim());
            }
        }
        return List.copyOf(ergebnis);
    }

    public String updateHangarAutor() {
        return Karten.text(abschnitt("update"), "hangar-author", "").trim();
    }

    public String updateHangarSlug() {
        return Karten.text(abschnitt("update"), "hangar-slug", "").trim();
    }

    public String updateGithubRepository() {
        return Karten.text(abschnitt("update"), "github-repository", "thelightrixx/PunishSystem").trim();
    }

    public String updateChannel() {
        String kanal = Karten.text(abschnitt("update"), "channel", "Release");
        return kanal == null || kanal.isBlank() ? "Release" : kanal.trim();
    }

    public boolean updateAutoCheckBeimStart() {
        return Karten.wahr(abschnitt("update"), "auto-check-beim-start", true);
    }

    public long updateIntervallMinuten() {
        long minuten = holeLang("update", "intervall-minuten", 60L);
        return Math.min(Math.max(minuten, 0L), 60L * 24L * 7L);
    }

    @Override
    public int ipAufbewahrungTage() {
        long tage = Karten.zahl(abschnitt("datenschutz"), "ip-aufbewahrung-tage", 90L);
        if (tage < 1 || tage > 3650) {
            LOG.warn("datenschutz.ip-aufbewahrung-tage außerhalb 1-3650, nutze 90.");
            return 90;
        }
        return (int) tage;
    }

    public boolean updateBestaetigungFuerApply() {
        return Karten.wahr(abschnitt("update"), "bestaetigung-fuer-apply", true);
    }

    public long chatfilterFensterMillis() {
        long minuten = holeLang("chatfilter", "fenster-minuten", 60L);
        if (minuten < 1L) {
            return 60L * 60L * 1000L;
        }
        return Math.min(minuten, 60L * 24L * 30L) * 60L * 1000L;
    }

    public synchronized List<ChatfilterStaffelService.Stufe> chatfilterStaffel() {
        return chatfilterStaffel;
    }

    @Override
    public String praefix() {
        String wert = Karten.text(konfiguration, "prefix", null);
        if (wert == null) {
            LOG.warn("prefix fehlt in config/general.yml, nutze Standard-Prefix.");
            return STANDARD_PREFIX;
        }
        return wert;
    }

    @Override
    public String nachricht(String schluessel) {
        return ProxyTexte.nachricht(abschnitt("messages"), schluessel);
    }

    @Override
    public int verstoesseMaxPunkte() {
        return Math.max(1, holeInt("verstoesse", "max-punkte", 6));
    }

    @Override
    public String verstoesseAutoBannDauer() {
        return holeText("verstoesse", "auto-bann-dauer", "7d");
    }

    @Override
    public VerstossStufe verstossStandardStufe() {
        String roh = holeText("verstoesse", "default-stufe", "medium");
        var parsed = VerstossStufe.parse(roh);
        if (parsed.isEmpty()) {
            LOG.warn("verstoesse.default-stufe '{}' ist ungültig, nutze medium.", roh);
            return VerstossStufe.standard();
        }
        return parsed.get();
    }

    private Map<String, Object> stufenAbschnitt() {
        Map<String, Object> verstoesse = abschnitt("verstoesse");
        Map<String, Object> stufen = Karten.abschnitt(verstoesse, "stufen");
        return stufen == null ? Map.of() : stufen;
    }

    @Override
    public long verstossStufenDauerMillis(VerstossStufe stufe) {
        VerstossStufe effektiv = stufe == null ? VerstossStufe.standard() : stufe;
        Map<String, Object> eintrag = Karten.abschnitt(stufenAbschnitt(), effektiv.schluessel());
        String roh = eintrag == null
                ? effektiv.standardDauerText() : Karten.text(eintrag, "dauer", effektiv.standardDauerText());
        try {
            var geparst = new TimeParser().parsen(roh == null ? "" : roh.trim());
            if (geparst instanceof ParseResult.Geltzeit(long millis) && millis > 0) {
                return millis;
            }
            LOG.warn("verstoesse.stufen.{}.dauer '{}' ist ungültig, nutze {}.",
                    effektiv.schluessel(), roh, effektiv.standardDauerText());
        } catch (RuntimeException e) {
            LOG.warn("verstoesse.stufen.{}.dauer '{}' ist ungültig, nutze {}.",
                    effektiv.schluessel(), roh, effektiv.standardDauerText(), e);
        }
        return effektiv.standardDauerMillis();
    }

    @Override
    public int verstossStufenPunkte(VerstossStufe stufe) {
        VerstossStufe effektiv = stufe == null ? VerstossStufe.standard() : stufe;
        Map<String, Object> eintrag = Karten.abschnitt(stufenAbschnitt(), effektiv.schluessel());
        int wert = eintrag == null
                ? effektiv.standardPunkte() : intImBereich(Karten.zahl(eintrag, "punkte", effektiv.standardPunkte()),
                        effektiv.standardPunkte(), "verstoesse.stufen." + effektiv.schluessel() + ".punkte");
        if (wert < 1) {
            LOG.warn("verstoesse.stufen.{}.punkte '{}' ist ungültig (min. 1), nutze {}.",
                    effektiv.schluessel(), wert, effektiv.standardPunkte());
            return effektiv.standardPunkte();
        }
        return wert;
    }

    private Map<String, Object> warnEskalationAbschnitt() {
        Map<String, Object> warns = abschnitt("warns");
        if (warns == null || warns.isEmpty()) {
            return null;
        }
        return Karten.abschnitt(warns, "eskalation");
    }

    @Override
    public boolean warnEskalationAktiv() {
        Map<String, Object> eskalation = warnEskalationAbschnitt();
        if (eskalation == null) {
            return true;
        }
        return Karten.wahr(eskalation, "aktiv", true);
    }

    @Override
    public long warnAblaufMillis() {
        Map<String, Object> warns = abschnitt("warns");
        if (warns == null || warns.isEmpty()) {
            return 0L;
        }
        String roh = Karten.text(warns, "ablauf", "0");
        if (roh == null || roh.isBlank()
                || roh.equalsIgnoreCase("aus") || roh.equalsIgnoreCase("off")
                || roh.equalsIgnoreCase("nie") || roh.equals("0")) {
            return 0L;
        }
        var geparst = new TimeParser().parsen(roh);
        if (geparst instanceof ParseResult.Geltzeit geltzeit) {
            return geltzeit.millis();
        }
        LOG.warn("warns.ablauf '{}' ist ungültig (erwartet z. B. 30d oder aus), nutze unbegrenzt.", roh);
        return 0L;
    }

    @Override
    public Map<Integer, VerstossStufe> warnEskalationsSchwellen() {
        Map<String, Object> eskalation = warnEskalationAbschnitt();
        if (eskalation == null || !eskalation.containsKey("schwellen")) {
            return Konfiguration.standardWarnSchwellen();
        }
        return Konfiguration.normiereWarnSchwellen(Karten.liste(eskalation, "schwellen"));
    }

    @Override
    public LimitSnapshot limitSnapshot() {
        Map<String, Object> cfg = konfiguration;
        Map<String, Object> v = Karten.abschnitt(cfg, "verstoesse");
        int max = 6;
        String dauer = "7d";
        if (v != null) {
            max = Math.max(1, intImBereich(Karten.zahl(v, "max-punkte", 6), 6, "verstoesse.max-punkte"));
            dauer = Karten.text(v, "auto-bann-dauer", "7d");
        }
        return new LimitSnapshot(max, dauer);
    }

    private long limitMinuten(String schluessel, long standard) {
        long wert = holeLang("limits", schluessel, standard);
        return wert <= 0 ? standard : Math.min(wert, Long.MAX_VALUE / 60000L);
    }

    @Override
    public long timeoutMaxMinuten() {
        return limitMinuten("timeout-max-minuten", 1440L);
    }

    @Override
    public long muteMaxMinuten() {
        return limitMinuten("mute-max-minuten", 43200L);
    }

    @Override
    public int ipGeteiltWarnAb() {
        return Math.max(1, holeInt("limits", "ip-geteilt-warn-ab", 4));
    }

    @Override
    public int ipGeteiltBlockAb() {
        return Math.max(2, holeInt("limits", "ip-geteilt-block-ab", 11));
    }

    @Override
    public int ipGeteiltBestaetigungAb() {
        int wert = holeInt("limits", "ip-geteilt-bestaetigung-ab", 2);
        if (wert <= 0) {
            return Integer.MAX_VALUE;
        }
        return Math.max(1, wert);
    }

    @Override
    public long freezeMaxMinuten() {
        Object roh = holeRoh("limits", "freeze-max-minuten");
        if (roh == null) {
            return muteMaxMinuten();
        }
        long wert = holeLang("limits", "freeze-max-minuten", 43200L);
        if (wert <= 0) {
            return muteMaxMinuten();
        }
        return Math.min(wert, Long.MAX_VALUE / 60000L);
    }

    @Override
    public long banMaxMinuten() {
        return limitMinuten("ban-max-minuten", 525600L);
    }

    @Override
    public long banMinMinuten() {
        long fallback = timeoutMaxMinuten();
        Object roh = holeRoh("limits", "ban-min-minuten");
        if (roh == null) {
            return Math.min(fallback, banMaxMinuten());
        }
        long wert = holeLang("limits", "ban-min-minuten", fallback);
        if (wert <= 0) {
            return Math.min(fallback, banMaxMinuten());
        }
        long gedeckelt = Math.min(wert, Long.MAX_VALUE / 60000L);
        long max = banMaxMinuten();
        if (gedeckelt > max) {
            LOG.warn("limits.ban-min-minuten ({}) > limits.ban-max-minuten ({}), deckele auf Max.",
                    gedeckelt, max);
            return max;
        }
        return Math.max(1L, gedeckelt);
    }

    @Override
    public boolean bestaetigungPardonAll() {
        return leseBestaetigung("pardon-all");
    }

    @Override
    public boolean bestaetigungKickAll() {
        return leseBestaetigung("kick-all");
    }

    @Override
    public boolean bestaetigungBanAll() {
        return leseBestaetigung("ban-all");
    }

    @Override
    public boolean bestaetigungMuteAll() {
        return leseBestaetigung("mute-all");
    }

    @Override
    public boolean bestaetigungTimeoutAll() {
        return leseBestaetigung("timeout-all");
    }

    @Override
    public boolean bestaetigungUnmuteAll() {
        return leseBestaetigung("unmute-all");
    }

    @Override
    public boolean bestaetigungUntimeoutAll() {
        return leseBestaetigung("untimeout-all");
    }

    private boolean leseBestaetigung(String schluessel) {
        return schalter("bestaetigungen", schluessel, true);
    }

    private boolean schalter(String abschnitt, String schluessel, boolean standard) {
        Object roh = holeRoh(abschnitt, schluessel);
        if (roh instanceof Boolean bool) {
            return bool;
        }
        if (roh != null) {
            LOG.warn("{}.{} ist kein Boolean. Verwende den sicheren Standard {}.", abschnitt, schluessel, standard);
        }
        return standard;
    }

    @Override
    public boolean schutzFailClosed() {
        return schalter("schutz", "fail-closed", true);
    }

    @Override
    public boolean selbstbestrafungErlaubt() {
        return schalter("schutz", "selbstbestrafung-erlaubt", false);
    }

    @Override
    public boolean offlineAllowNeverSeen() {
        return schalter("offline-resolution", "allow-never-seen", false);
    }

    public SpeicherTyp speicherTyp() {
        return SpeicherEinstellungen.typ(abschnitt("speicher"));
    }

    public boolean speicherMigration() {
        return SpeicherEinstellungen.migration(abschnitt("speicher"));
    }

    public MysqlKonfiguration mysqlKonfiguration() {
        return SpeicherEinstellungen.mysql(abschnitt("speicher"));
    }

    @Override
    public ZoneId anzeigeZone() {
        String roh = Karten.text(konfiguration, "anzeige-zone", "Europe/Berlin");
        if (roh == null || roh.isBlank()) {
            return ZoneId.of("Europe/Berlin");
        }
        try {
            return ZoneId.of(roh.trim());
        } catch (DateTimeException e) {
            LOG.warn("Ungültige anzeige-zone '{}', nutze Europe/Berlin.", roh);
            return ZoneId.of("Europe/Berlin");
        }
    }

    @Override
    public int historyEintraegeProSeite() {
        return Math.min(100, Math.max(1, holeInt("history", "eintraege-pro-seite", 10)));
    }

    @Override
    public long reportCooldownSekunden() {
        long wert = holeLang("reports", "cooldown-sekunden", 60L);
        return Math.max(0L, Math.min(wert, 3600L));
    }

    @Override
    public long reportCooldownIpSekunden() {
        return Math.clamp(holeLang("reports", "cooldown-ip-sekunden", 60L), 0L, 3600L);
    }

    @Override
    public long reportErinnerungMinuten() {
        return Math.clamp(holeLang("reports", "erinnerung-minuten", 15L), 0L, 1440L);
    }

    @Override
    public long reportUebernahmeTimeoutMinuten() {
        return Math.clamp(holeLang("reports", "uebernahme-timeout-minuten", 0L), 0L, 10_080L);
    }

    @Override
    public int reportMaxOffenProReporter() {
        return Math.min(50, Math.max(1, holeInt("reports", "max-offen-pro-reporter", 3)));
    }

    @Override
    public long reportDuplikatSperreMinuten() {
        long wert = holeLang("reports", "duplikat-sperre-minuten", 10L);
        return Math.max(0L, Math.min(wert, 1440L));
    }

    @Override
    public List<String> tabDauerListe() {
        List<String> liste = holeListe("tab", "dauer-liste");
        return liste.isEmpty() ? List.of("10m", "1h", "6h", "1d", "7d", "30d", "perm") : liste;
    }

    @Override
    public List<String> tabGrundListe() {
        List<String> liste = holeListe("tab", "grund-liste");
        return liste.isEmpty()
                ? List.of("Beleidigung", "Spamming", "Cheating", "Teaming", "Bugusing", "Hacking")
                : liste;
    }

    @Override
    public List<String> grundListe(String befehl) {
        List<String> liste = vorschlaege.vorschlaegeFuer(befehl, "gruende");
        return liste.isEmpty() ? tabGrundListe() : liste;
    }

    @Override
    public List<String> dauerListe(String befehl) {
        List<String> liste = vorschlaege.vorschlaegeFuer(befehl, "dauern");
        return liste.isEmpty() ? tabDauerListe() : liste;
    }

    @Override
    public String empfohleneDauer(String befehl, String grund) {
        return vorschlaege.empfohleneDauer(befehl, grund);
    }

    @Override
    public Map<String, String> vorlagenFuer(String befehl) {
        return vorschlaege.vorlagenFuer(befehl);
    }

    @Override
    public List<Vorlage> vorlagen() {
        return vorschlaege.vorlagen();
    }

    @Override
    public List<String> muteBlockierteBefehle() {
        Map<String, Object> mute = abschnitt("mute");
        if (!mute.containsKey("blockierte-befehle")) {
            return List.of(
                    "/msg", "/tell", "/w", "/whisper", "/t",
                    "/r", "/reply",
                    "/me", "/action",
                    "/tellraw", "/say", "/teammsg",
                    "/title",
                    "/pm", "/dm", "/message",
                    "/party", "/p",
                    "/guild", "/g",
                    "/plot",
                    "/channel", "/ch",
                    "/mail", "/nick", "/emsg", "/ereply", "/m");
        }
        return Karten.liste(mute, "blockierte-befehle").stream()
                .filter(e -> e != null && !String.valueOf(e).isBlank())
                .map(e -> String.valueOf(e).trim().toLowerCase(Locale.ROOT))
                .map(e -> e.startsWith("/") ? e : "/" + e)
                .distinct()
                .toList();
    }

    @Override
    public String standardGrund(String aktion) {
        Map<String, Object> defaults = abschnitt("defaults");
        if (!defaults.containsKey(aktion)) {
            LOG.warn("Fehlender defaults-Key '{}' in config/general.yml, nutze Fallback-Text.", aktion);
            return STANDARD_GRUND;
        }
        Object roh = defaults.get(aktion);
        return roh == null ? STANDARD_GRUND : String.valueOf(roh);
    }

    @Override
    public String screen(String typ) {
        Map<String, Object> screens = abschnitt("screens");
        Object roh = screens.get(typ);
        if (roh == null) {
            LOG.warn("screens.{} fehlt in config/screens.yml, nutze eingebauten Fallback-Text.", typ);
            return ProxyTexte.standardScreen(typ);
        }
        return String.valueOf(roh);
    }

    @Override
    public boolean broadcastAktiv(String typ) {
        Map<String, Object> broadcasts = abschnitt("broadcasts");
        Map<String, Object> eintrag = Karten.abschnitt(broadcasts, typ);
        if (eintrag == null) {
            return true;
        }
        return Karten.wahr(eintrag, "aktiv", true);
    }

    @Override
    public String broadcastNachricht(String typ) {
        Map<String, Object> broadcasts = abschnitt("broadcasts");
        Map<String, Object> eintrag = Karten.abschnitt(broadcasts, typ);
        if (eintrag == null) {
            LOG.warn("Kein Broadcast-Text für Typ '{}' (unbekannt), nutze Fallback-Text.", typ);
            return "<gray>[<yellow>Broadcast<gray>] <white>%spieler% <gray>%grund%";
        }
        String nachricht = Karten.text(eintrag, "nachricht", "");
        if (nachricht.isBlank()) {
            LOG.warn("Broadcast-Text für Typ '{}' ist leer, nutze Fallback-Text.", typ);
            return "<gray>[<yellow>Broadcast<gray>] <white>%spieler% <gray>%grund%";
        }
        return nachricht;
    }

    @Override
    public boolean verpassteBroadcastsAktiv() {
        Map<String, Object> verpasst = Karten.abschnitt(abschnitt("broadcasts"), "verpasst");
        if (verpasst == null) {
            return true;
        }
        return Karten.wahr(verpasst, "aktiv", true);
    }

    @Override
    public String bannUnbanAntragLink() {
        return Karten.text(abschnitt("bann-unban-antrag"), "link", "").trim();
    }

    @Override
    public String bannUnbanAntragText() {
        String text = Karten.text(abschnitt("bann-unban-antrag"), "text", null);
        if (text == null || text.isBlank()) {
            return Konfiguration.super.bannUnbanAntragText();
        }
        return text;
    }

    @Override
    public boolean altWacheAktiv() {
        return Karten.wahr(abschnitt("alt-wache"), "aktiv", true);
    }

    @Override
    public long altWacheCooldownMinuten() {
        long minuten = holeLang("alt-wache", "cooldown-minuten", 30L);
        if (minuten < 1L) {
            LOG.warn("alt-wache.cooldown-minuten < 1, nutze 1 (config/general.yml).");
            return 1L;
        }
        return Math.min(minuten, 1440L);
    }

    @Override
    public String verpassteKopf() {
        Map<String, Object> verpasst = Karten.abschnitt(abschnitt("broadcasts"), "verpasst");
        if (verpasst == null) {
            return Konfiguration.super.verpassteKopf();
        }
        String kopf = Karten.text(verpasst, "kopf", null);
        if (kopf == null || kopf.isBlank()) {
            LOG.warn("broadcasts.verpasst.kopf fehlt/leer in broadcasts.yml, nutze Standard-Kopf.");
            return Konfiguration.super.verpassteKopf();
        }
        return kopf;
    }

    @Override
    public String verpasstePrefix() {
        Map<String, Object> verpasst = Karten.abschnitt(abschnitt("broadcasts"), "verpasst");
        if (verpasst == null) {
            return Konfiguration.super.verpasstePrefix();
        }
        String prefix = Karten.text(verpasst, "prefix", null);
        if (prefix == null || prefix.isBlank()) {
            LOG.warn("broadcasts.verpasst.prefix fehlt/leer in broadcasts.yml, nutze Standard-Prefix.");
            return Konfiguration.super.verpasstePrefix();
        }
        return prefix;
    }

    @Override
    public String serverName() {
        Map<String, Object> netzwerk = abschnitt("netzwerk");
        String normiert = ServerScope.normalisiereServerName(Karten.text(netzwerk, "server-name", null));
        if (normiert != null) {
            return normiert;
        }
        return ServerScope.UNBEKANNT_WERT;
    }

    /**
     * Pro Bridge ein eigenes Secret. Der Schlüssel ist der normalisierte
     * Velocity-Servername, der Wert das nur dieser Bridge bekannte Secret.
     * Ein globales tunnel-secret wird auf dem Proxy nicht mehr verwendet.
     */
    public Map<String, String> brueckenSecrets() {
        return BrueckenKonfiguration.leseSecrets(abschnitt("netzwerk"));
    }

    public boolean direktAktiv() {
        return Karten.wahr(Karten.abschnitt(abschnitt("netzwerk"), "direkt"), "aktiv", false);
    }

    public String direktHost() {
        return Karten.text(Karten.abschnitt(abschnitt("netzwerk"), "direkt"), "host", "127.0.0.1").trim();
    }

    public int direktPort() {
        long port = Karten.zahl(Karten.abschnitt(abschnitt("netzwerk"), "direkt"), "port", 25954);
        return port >= 1 && port <= 65535 ? (int) port : -1;
    }

    /**
     * Schreibt netzwerk.bridge-secrets in die general.yml, ohne andere Zeilen
     * oder Kommentare anzutasten, und lädt die Konfiguration neu.
     */
    public synchronized void speichereBrueckenSecrets(Map<String, String> secrets) {
        Objects.requireNonNull(secrets, "Die Secrets dürfen nicht null sein.");
        try {
            var pfad = generalDatei.toPath();
            String alt = Files.readString(pfad);
            String neu = ersetzeBridgeSecrets(alt, secrets);
            var fehler = new ArrayList<String>();
            var kandidat = dateien.laden(fehler);
            var speicher = Karten.abschnitt(kandidat, "speicher");
            if (!fehler.isEmpty() || speicher == null || !SpeicherEinstellungen.gueltigerTyp(speicher.get("typ"))) {
                throw new IllegalStateException("Setup abgebrochen. Zuerst alle Konfigurationsdateien prüfen.");
            }
            DateiSicherung.aktualisiereKonfiguration(pfad, alt, neu);
            try {
                laden();
                if (!letzterLadefehler.isBlank() || !brueckenSecrets().equals(secrets)) {
                    throw new IllegalStateException("Neue Bridge-Zuordnungen nicht vollständig übernommen.");
                }
            } catch (RuntimeException fehlerBeimLaden) {
                try {
                    String aktuell = Files.readString(pfad);
                    if (aktuell.equals(neu)) {
                        DateiSicherung.aktualisiereKonfiguration(pfad, neu, alt);
                    }
                } catch (IOException e) {
                    fehlerBeimLaden.addSuppressed(e);
                }
                throw fehlerBeimLaden;
            }
        } catch (IOException e) {
            throw new IllegalStateException("general.yml konnte nicht geschrieben werden.", e);
        }
    }

    static String ersetzeBridgeSecrets(String text, Map<String, String> secrets) {
        return BrueckenKonfiguration.ersetze(text, secrets);
    }

    @Override
    public List<String> bekannteServer() {
        List<String> normiert = new ArrayList<>();
        for (Object roh : Karten.liste(abschnitt("netzwerk"), "server-liste")) {
            String name = ServerScope.normalisiereServerName(
                    roh == null ? null : String.valueOf(roh));
            if (name != null && !normiert.contains(name)) {
                normiert.add(name);
            }
        }

        try {
            for (var server : proxy.getAllServers()) {
                String name = ServerScope.normalisiereServerName(
                        server.getServerInfo().getName());
                if (name != null && !normiert.contains(name)) {
                    normiert.add(name);
                }
            }
        } catch (RuntimeException e) {
            LOG.debug("Live-Serverliste nicht verfügbar, nutze Config-Fallback.", e);
        }
        String eigener = serverName();
        if (!eigener.equals(ServerScope.UNBEKANNT_WERT) && !normiert.contains(eigener)) {
            normiert.add(eigener);
        }
        normiert.sort(String.CASE_INSENSITIVE_ORDER);
        return List.copyOf(normiert);
    }

    @Override
    public ServerScope standardScope() {
        String eigener = serverName();
        if (eigener.equals(ServerScope.UNBEKANNT_WERT)) {
            return ServerScope.unbekannt();
        }
        return ServerScope.server(eigener);
    }
}

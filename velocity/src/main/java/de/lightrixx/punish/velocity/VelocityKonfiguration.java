package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.RangBuendel;
import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.storage.Karten;
import de.lightrixx.punish.storage.mysql.MysqlKonfiguration;
import de.lightrixx.punish.storage.mysql.SpeicherTyp;
import de.lightrixx.punish.util.TimeParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class VelocityKonfiguration implements Konfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(VelocityKonfiguration.class);
    private static final String STANDARD_PREFIX = "<dark_gray>[<red>PunishSystem<dark_gray>]";
    private static final String STANDARD_NACHRICHT = "<red>Eine Nachricht konnte nicht geladen werden.";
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
        } catch (Exception e) {
            throw new IllegalStateException("Konfiguration wegen fehlgeschlagener Legacy-Migration nicht geladen.", e);
        }
        try {
            sicherstellen();
        } catch (Exception e) {
            LOG.warn("Standard-Config konnte nicht sichergestellt werden.", e);
        }
        java.util.List<String> korrupt = new java.util.ArrayList<>();
        Map<String, Object> zusammen = dateien.laden(korrupt);
        Map<String, Object> speicher = Karten.abschnitt(zusammen, "speicher");
        if (speicher == null || !gueltigerSpeicher(speicher.get("typ"))) {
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
        liesChatfilterStaffel();
        try {
            RangBuendel.ladenAusAbschnitt(Karten.abschnitt(zusammen, "rang-buendel"));
        } catch (Exception e) {
            LOG.warn("Rang-Bündel konnten nicht geladen werden (nur direkte Rechte aktiv).", e);
        }
        try {
            RangBuendel.ladenGewichteAusAbschnitt(Karten.abschnitt(zusammen, "rang-gewicht"));
        } catch (Exception e) {
            LOG.debug("Rang-Gewichte konnten nicht geladen werden, nutze Standards.", e);
        }
        pruefeConfigVersion();
        validiere();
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
    public String configVersion() {        try {
            Object roh = konfiguration.get("config-version");
            if (roh == null || String.valueOf(roh).isBlank()) {
                return Konfiguration.AKTUELLE_CONFIG_VERSION;
            }
            return String.valueOf(roh).trim();
        } catch (Exception e) {
            return Konfiguration.AKTUELLE_CONFIG_VERSION;
        }
    }

    void pruefeConfigVersion() {        try {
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
        } catch (Exception e) {
            LOG.debug("Config-Versionscheck übersprungen.", e);
        }
    }

    private void validiere() {
        String fehlmeldungslink = holeText("vpn-schutz", "fehlmeldungslink", "").trim();
        if (!fehlmeldungslink.isEmpty() && pruefeVpnFehlmeldungslink(fehlmeldungslink).isEmpty()) {
            LOG.warn("vpn-schutz.fehlmeldungslink ist ungültig. Erwartet wird eine absolute HTTPS-URL ohne Zugangsdaten.");
        }
        if (holeInt("verstoesse", "max-punkte", 6) < 1) {
            LOG.warn("verstoesse.max-punkte < 1 ist ungültig, nutze 1 als Minimum (config/general.yml).");
        }
        String autoDauer = holeText("verstoesse", "auto-bann-dauer", "7d");
        try {
            var geparst = new TimeParser().parsen(autoDauer);
            if (!(geparst instanceof ParseResult.Geltzeit)
                    && !(geparst instanceof ParseResult.Permanent)) {
                LOG.warn("verstoesse.auto-bann-dauer '{}' ist ungültig, nutze 7d-Fallback (config/general.yml).", autoDauer);
            }
        } catch (Exception e) {
            LOG.warn("verstoesse.auto-bann-dauer '{}' ist ungültig, nutze 7d-Fallback (config/general.yml).", autoDauer, e);
        }
        if (VerstossStufe.parse(holeText("verstoesse", "default-stufe", "medium")).isEmpty()) {
            LOG.warn("verstoesse.default-stufe '{}' ist ungültig (erlaubt: low, medium, high), nutze medium (config/general.yml).",
                    holeText("verstoesse", "default-stufe", "?"));
        }
        for (VerstossStufe stufe : VerstossStufe.values()) {
            Map<String, Object> stufen = Karten.abschnitt(abschnitt("verstoesse"), "stufen");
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
            } catch (Exception e) {
                LOG.warn("verstoesse.stufen.{}.dauer '{}' ist ungültig, nutze {} (config/general.yml).",
                        stufe.schluessel(), dauer, stufe.standardDauerText(), e);
            }
        }
        try {
            Map<String, Object> eskalation = warnEskalationAbschnitt();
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
        } catch (Exception e) {
            LOG.warn("warns.eskalation konnte nicht validiert werden (config/general.yml).", e);
        }
        try {
            anzeigeZone();
        } catch (Exception e) {
            LOG.warn("anzeige-zone ist ungültig, nutze System-Default (config/general.yml, Key anzeige-zone).", e);
        }
        int seite = holeInt("history", "eintraege-pro-seite", 10);
        if (seite < 1 || seite > 100) {
            LOG.warn("history.eintraege-pro-seite außerhalb 1-100, wird auf 1-100 geclampt (config/general.yml).");
        }
        validiereLimits();
        validiereReports();
    }

    private void validiereLimits() {
        validiereLimit("timeout-max-minuten", timeoutMaxMinuten(), 1440L);
        validiereLimit("mute-max-minuten", muteMaxMinuten(), 43200L);
        validiereLimit("ban-max-minuten", banMaxMinuten(), 525600L);
        Object freezeRoh = holeRoh("limits", "freeze-max-minuten");
        if (freezeRoh != null) {
            try {
                long freezeWert = Karten.zahl(abschnitt("limits"), "freeze-max-minuten", 43200L);
                if (freezeWert <= 0) {
                    LOG.warn("limits.freeze-max-minuten ({}): ungültig, es gilt mute-max-minuten "
                            + "als Fallback (config/general.yml).", freezeWert);
                }
            } catch (Exception e) {
                LOG.debug("Freeze-Limit-Validierung übersprungen.", e);
            }
        }
        Object banMinRoh = holeRoh("limits", "ban-min-minuten");
        if (banMinRoh != null) {
            try {
                long banMinWert = Karten.zahl(abschnitt("limits"), "ban-min-minuten", 1440L);
                if (banMinWert <= 0) {
                    LOG.warn("limits.ban-min-minuten ({}): ungültig, es gilt timeout-max-minuten "
                            + "als Ban-Min (config/general.yml).", banMinWert);
                }
            } catch (Exception e) {
                LOG.debug("Ban-Min-Validierung übersprungen.", e);
            }
        }
        if (ipGeteiltWarnAb() > ipGeteiltBlockAb()) {
            LOG.warn("limits.ip-geteilt-warn-ab ({}) liegt über limits.ip-geteilt-block-ab ({}) (config/general.yml).",
                    ipGeteiltWarnAb(), ipGeteiltBlockAb());
        }
    }

    private void validiereLimit(String schluessel, long effektiv, long standard) {
        Object roh = holeRoh("limits", schluessel);
        if (roh != null && effektiv == standard) {
            try {
                long gewuenscht = Karten.zahl(abschnitt("limits"), schluessel, standard);
                if (gewuenscht != standard) {
                    LOG.warn("limits.{} ({}) ungültig, nutze {} (config/general.yml).",
                            schluessel, gewuenscht, standard);
                }
            } catch (Exception e) {
                LOG.debug("Limit-Validierung für {} übersprungen.", schluessel, e);
            }
        }
    }

    private void validiereReports() {
        long cooldown = holeLang("reports", "cooldown-sekunden", 60L);
        if (cooldown < 0) {
            LOG.warn("reports.cooldown-sekunden < 0, nutze 0 (config/general.yml).");
        }
        int maxOffen = holeInt("reports", "max-offen-pro-reporter", 3);
        if (maxOffen < 1) {
            LOG.warn("reports.max-offen-pro-reporter < 1, nutze 1 (config/general.yml).");
        }
        long duplikat = holeLang("reports", "duplikat-sperre-minuten", 10L);
        if (duplikat < 0) {
            LOG.warn("reports.duplikat-sperre-minuten < 0, nutze 0 (config/general.yml).");
        }
    }

    private Map<String, Object> abschnitt(String name) {
        Map<String, Object> abschnitt = Karten.abschnitt(konfiguration, name);
        return abschnitt == null ? Map.of() : abschnitt;
    }

    private String holeText(String abschnitt, String schluessel, String standard) {
        return Karten.text(abschnitt(abschnitt), schluessel, standard);
    }

    private int holeInt(String abschnitt, String schluessel, int standard) {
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

    private long holeLang(String abschnitt, String schluessel, long standard) {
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

    private Object holeRoh(String abschnitt, String schluessel) {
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
        return java.util.Collections.unmodifiableMap(
                new java.util.LinkedHashMap<>(abschnitt(schluessel)));
    }

    @Override
    public List<String> strafkatalogRegeln() {
        return Strafkatalog.lesen(moderationsAbschnitt("strafkatalog")).keySet().stream().sorted().toList();
    }

    public boolean chatfilterKlartextUbertragen() {
        java.util.Map<String, Object> abschnitt = abschnitt("chatfilter");
        if (!abschnitt.containsKey("klartext-uebertragen")) {
            return true;
        }
        return Karten.wahr(abschnitt, "klartext-uebertragen", true);
    }

    public boolean chatfilterModellSync() {
        Object roh = abschnitt("chatfilter").get("modell-sync");
        if (roh == null) {
            return true;
        }
        return Karten.wahr(abschnitt("chatfilter"), "modell-sync", true);
    }

    public boolean chatfilterAutoDownload() {
        Object roh = abschnitt("chatfilter").get("auto-download");
        if (roh == null) {
            return true;
        }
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
        Object roh = abschnitt("update").get("auto-check-beim-start");
        if (roh == null) {
            return true;
        }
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
        Object roh = abschnitt("update").get("bestaetigung-fuer-apply");
        if (roh == null) {
            return true;
        }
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

    private void liesChatfilterStaffel() {
        Map<String, Object> chatfilter = abschnitt("chatfilter");
        if (!chatfilter.containsKey("staffel")) {
            chatfilterStaffel = List.of(new ChatfilterStaffelService.Stufe(5,
                    ChatfilterStaffelService.Aktion.WARN, 0L, null));
            return;
        }
        if (!(chatfilter.get("staffel") instanceof List<?> liste)) {
            LOG.warn("chatfilter.staffel muss eine Liste sein. Bisherige Staffel bleibt erhalten.");
            return;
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
                    long max = muteMaxMinuten() * 60L * 1000L;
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
                return;
            }
        }
        ergebnis.sort(java.util.Comparator.comparingInt(ChatfilterStaffelService.Stufe::anzahl));
        chatfilterStaffel = ergebnis.stream().distinct().toList();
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
        Map<String, Object> messages = abschnitt("messages");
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

    static String eingebauteNachricht(String schluessel) {
        if (schluessel == null) {
            return null;
        }
        String ausJar = nachrichtAusJarDefault(schluessel);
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

    private static volatile Map<String, Object> jarDefaultCache;

    static String nachrichtAusJarDefault(String schluessel) {
        try {
            Map<String, Object> jar = jarDefaultCache;
            if (jar == null) {
                try (InputStream in = VelocityKonfiguration.class.getResourceAsStream("/config/messages.yml")) {
                    if (in == null) {
                        return null;
                    }
                    Object geladen = KonfigurationsDateien.safeYaml().load(in);
                    if (!(geladen instanceof Map)) {
                        return null;
                    }
                    Map<String, Object> tmp = new java.util.LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : ((Map<?, ?>) geladen).entrySet()) {
                        if (e.getKey() != null) {
                            tmp.put(String.valueOf(e.getKey()), e.getValue());
                        }
                    }
                    jar = tmp;
                    jarDefaultCache = tmp;
                }
            }
            Object messages = jar.get("messages");
            if (!(messages instanceof Map)) {
                return null;
            }
            Object wert = ((Map<?, ?>) messages).get(schluessel);
            if (wert == null) {
                return null;
            }
            String text = String.valueOf(wert);
            return text.isBlank() ? null : text;
        } catch (Exception e) {
            return null;
        }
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
        } catch (Exception e) {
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

    @Override
    public long timeoutMaxMinuten() {
        long wert = holeLang("limits", "timeout-max-minuten", 1440L);
        if (wert <= 0) {
            return 1440L;
        }
        return Math.min(wert, Long.MAX_VALUE / 60000L);
    }

    @Override
    public long muteMaxMinuten() {
        long wert = holeLang("limits", "mute-max-minuten", 43200L);
        if (wert <= 0) {
            return 43200L;
        }
        return Math.min(wert, Long.MAX_VALUE / 60000L);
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
        long wert = holeLang("limits", "ban-max-minuten", 525600L);
        if (wert <= 0) {
            return 525600L;
        }
        return Math.min(wert, Long.MAX_VALUE / 60000L);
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
        Object roh = holeRoh("bestaetigungen", schluessel);
        if (roh instanceof Boolean bool) {
            return bool;
        }
        if (roh == null) {
            return true;
        }
        LOG.warn("bestaetigungen.{} ist kein Boolean (Wert: '{}'), erzwinge true (fail-closed). Erlaubt: true/false.",
                schluessel, roh);
        return true;
    }

    @Override
    public boolean schutzFailClosed() {
        Object roh = holeRoh("schutz", "fail-closed");
        if (roh instanceof Boolean bool) {
            return bool;
        }
        if (roh == null) {
            return true;
        }
        LOG.warn("schutz.fail-closed ist kein Boolean (Wert: '{}'), erzwinge true (fail-closed).", roh);
        return true;
    }

    @Override
    public boolean selbstbestrafungErlaubt() {
        Object roh = holeRoh("schutz", "selbstbestrafung-erlaubt");
        if (roh instanceof Boolean bool) {
            return bool;
        }
        if (roh == null) {
            return false;
        }
        LOG.warn("schutz.selbstbestrafung-erlaubt ist kein Boolean (Wert: '{}'), nutze false.", roh);
        return false;
    }

    @Override
    public boolean offlineAllowNeverSeen() {
        Object roh = holeRoh("offline-resolution", "allow-never-seen");
        if (roh instanceof Boolean bool) {
            return bool;
        }
        if (roh == null) {
            return false;
        }
        LOG.warn("offline-resolution.allow-never-seen ist kein Boolean (Wert: '{}'), nutze false.", roh);
        return false;
    }

    private static boolean gueltigerSpeicher(Object roh) {
        if (!(roh instanceof String text) || text.isBlank()) { return false; }
        try {
            SpeicherTyp.ausWertStrikt(text);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public SpeicherTyp speicherTyp() {
        Object roh = holeRoh("speicher", "typ");
        if (roh == null) {
            return SpeicherTyp.MYSQL;
        }
        if (!(roh instanceof String text)) {
            LOG.warn("speicher.typ ist kein Text (Wert: '{}'), nutze mysql.", roh);
            return SpeicherTyp.MYSQL;
        }
        SpeicherTyp typ;
        try {
            typ = SpeicherTyp.ausWertStrikt(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("speicher.typ ist ungültig: '" + text + "'", e);
        }
        if (typ != SpeicherTyp.MYSQL) {
            LOG.warn("speicher.typ=yaml ist deprecated (Single-Server only). Für Netzwerke MySQL nutzen.");
        }
        return typ;
    }

    public boolean speicherMigration() {
        Object roh = holeRoh("speicher", "migration-beim-start");
        if (roh == null) {
            return true;
        }
        if (roh instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(roh).trim().toLowerCase(Locale.ROOT);
        if (List.of("true", "yes", "on", "1").contains(text)) {
            return true;
        }
        if (List.of("false", "no", "off", "0").contains(text)) {
            return false;
        }
        // Ein unbekannter Wert startet keine Migration; das entspricht dem bisherigen
        // Verhalten und verhindert einen unbeabsichtigten YAML-Import.
        LOG.warn("speicher.migration-beim-start ist kein gültiger Boolean (Wert: '{}'), nutze false.", roh);
        return false;
    }

    public MysqlKonfiguration mysqlKonfiguration() {
        Map<String, Object> unter = Karten.abschnitt(abschnitt("speicher"), "mysql");
        if (unter == null) {
            unter = Map.of();
        }
        String host = Karten.text(unter, "host", "127.0.0.1");
        long port = Karten.zahl(unter, "port", 3306L);
        String datenbank = Karten.text(unter, "datenbank", "punishsystem");
        String benutzer = Karten.text(unter, "benutzer", "punish");
        Object passwortRoh = unter.get("passwort");
        String passwort = passwortRoh == null ? "" : String.valueOf(passwortRoh);
        Object sslRoh = unter.get("use-ssl");
        if (sslRoh != null && !(sslRoh instanceof Boolean)) {
            LOG.warn("speicher.mysql.use-ssl ist kein Boolean (Wert: '{}'), werte als Text aus.", sslRoh);
        }
        boolean useSsl = sslRoh != null && Karten.wahr(unter, "use-ssl", false);
        long poolMax = Karten.zahl(unter, "pool-max", 10L);
        try {
            return new MysqlKonfiguration(host, Math.toIntExact(port), datenbank, benutzer, passwort, useSsl,
                    Math.toIntExact(poolMax));
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("speicher.mysql.port oder pool-max ist außerhalb des Integer-Bereichs.", e);
        } catch (IllegalArgumentException e) {
            LOG.error("speicher.mysql ist ungültig: {}", e.getMessage());
            throw e;
        }
    }

    @Override
    public ZoneId anzeigeZone() {
        String roh = Karten.text(konfiguration, "anzeige-zone", "Europe/Berlin");
        if (roh == null || roh.isBlank()) {
            return ZoneId.of("Europe/Berlin");
        }
        try {
            return ZoneId.of(roh.trim());
        } catch (Exception e) {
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
                .map(e -> String.valueOf(e).trim().toLowerCase(java.util.Locale.ROOT))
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
            return standardScreen(typ);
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

    private String standardScreen(String typ) {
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
        try {
            Map<String, Object> netzwerk = abschnitt("netzwerk");
            Map<String, Object> roh = Karten.abschnitt(netzwerk, "bridge-secrets");
            Map<String, String> ergebnis = new LinkedHashMap<>();
            if (roh != null) {
                for (Map.Entry<String, Object> eintrag : roh.entrySet()) {
                    String name = ServerScope.normalisiereServerName(eintrag.getKey());
                    if (name == null) {
                        LOG.warn("netzwerk.bridge-secrets: ungültiger Servername '{}' ignoriert.",
                                eintrag.getKey());
                        continue;
                    }
                    String secret = eintrag.getValue() == null ? ""
                            : String.valueOf(eintrag.getValue()).trim();
                    if (secret.isEmpty()) {
                        continue;
                    }
                    ergebnis.put(name, secret);
                }
            }
            if (ergebnis.isEmpty()) {
                String alt = Karten.text(netzwerk, "tunnel-secret", null);
                if (alt != null && !alt.isBlank()) {
                    LOG.warn("netzwerk.tunnel-secret wird auf dem Proxy nicht mehr verwendet. "
                            + "Bitte netzwerk.bridge-secrets mit einem eigenen Secret je Bridge setzen.");
                }
            }
            return Map.copyOf(ergebnis);
        } catch (Exception e) {
            LOG.warn("netzwerk.bridge-secrets konnte nicht gelesen werden.", e);
            return Map.of();
        }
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
            String alt = java.nio.file.Files.readString(pfad);
            String neu = ersetzeBridgeSecrets(alt, secrets);
            var fehler = new ArrayList<String>();
            var kandidat = dateien.laden(fehler);
            var speicher = Karten.abschnitt(kandidat, "speicher");
            if (!fehler.isEmpty() || speicher == null || !gueltigerSpeicher(speicher.get("typ"))) {
                throw new IllegalStateException("Setup abgebrochen. Zuerst alle Konfigurationsdateien prüfen.");
            }
            de.lightrixx.punish.storage.DateiSicherung.aktualisiereKonfiguration(pfad, alt, neu);
            try {
                laden();
                if (!letzterLadefehler.isBlank() || !brueckenSecrets().equals(secrets)) {
                    throw new IllegalStateException("Neue Bridge-Zuordnungen nicht vollständig übernommen.");
                }
            } catch (RuntimeException fehlerBeimLaden) {
                try {
                    String aktuell = java.nio.file.Files.readString(pfad);
                    if (aktuell.equals(neu)) {
                        de.lightrixx.punish.storage.DateiSicherung.aktualisiereKonfiguration(pfad, neu, alt);
                    }
                } catch (java.io.IOException e) {
                    fehlerBeimLaden.addSuppressed(e);
                }
                throw fehlerBeimLaden;
            }
        } catch (java.io.IOException e) {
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
        } catch (Exception e) {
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

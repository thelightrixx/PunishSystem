package de.lightrixx.punish.velocity;

import de.lightrixx.punish.command.PunishCommand;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.update.HangarUpdateService;
import de.lightrixx.punish.update.GithubUpdateService;
import de.lightrixx.punish.update.UpdateJarPruefung;
import de.lightrixx.punish.update.UpdateVergleich;
import de.lightrixx.punish.util.PluginVersion;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public final class VelocityUpdateBefehl extends PunishCommand {

    private static final Logger LOG = LoggerFactory.getLogger(VelocityUpdateBefehl.class);
    private static final long MAX_JAR_BYTES = 64L * 1024L * 1024L;
    private static final long VORSCHAU_FRIST_NANOS = Duration.ofMinutes(10).toNanos();
    private static final int MAX_VORSCHAUEN = 256;

    private final VelocityKonfiguration konfiguration;
    private final Supplier<String> versionLieferant;
    private final java.util.concurrent.atomic.AtomicBoolean laeuft = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile BrueckenKanal brueckenKanal;
    private volatile UpdateVerteilung updateVerteilung;
    private volatile HangarUpdateService.HttpAbruf httpAbruf = GithubUpdateService.standardAbruf();
    private record Abfrage(Quelle quelle, String version, java.time.Instant zeit) {}
    private volatile Abfrage letzteAbfrage;
    // Zugriff nur innerhalb der durch laeuft serialisierten Check- und Apply-Aufgaben.
    private final LinkedHashMap<String, Vorschau> vorschauen = new LinkedHashMap<>();

    private record Quelle(String repository, String kanal) {
        HangarUpdateService.ReleaseInfo pruefe(HangarUpdateService.HttpAbruf http) throws Exception {
            return GithubUpdateService.pruefe(repository, !"Release".equalsIgnoreCase(kanal), http);
        }
    }

    private record Vorschau(Quelle quelle, HangarUpdateService.ReleaseInfo release, UUID id, long zeit) {
        boolean abgelaufen() {
            return System.nanoTime() - zeit >= VORSCHAU_FRIST_NANOS;
        }
    }

    public VelocityUpdateBefehl(MessageService messageService,
                                VelocityKonfiguration konfiguration,
                                ProtectionService protectionService,
                                PlayerCache playerCache,
                                AuftragsPlaner planer,
                                de.lightrixx.punish.core.SpielerVerzeichnis verzeichnis,
                                Supplier<String> versionLieferant) {
        super(messageService, konfiguration, protectionService, playerCache, planer,
                Objects.requireNonNull(verzeichnis, "Das Spielerverzeichnis darf nicht null sein."));
        this.konfiguration = Objects.requireNonNull(konfiguration, "Die Konfiguration darf nicht null sein.");
        this.versionLieferant = Objects.requireNonNull(versionLieferant, "Der Versionslieferant darf nicht null sein.");
    }

    public void setBrueckenKanal(BrueckenKanal kanal) {
        this.brueckenKanal = kanal;
    }

    public void setUpdateVerteilung(UpdateVerteilung verteilung) {
        this.updateVerteilung = Objects.requireNonNull(verteilung,
                "Die Update-Verteilung darf nicht null sein.");
    }

    public void setHttpAbruf(HangarUpdateService.HttpAbruf abruf) {
        this.httpAbruf = Objects.requireNonNull(abruf, "Der HTTP-Abruf darf nicht null sein.");
    }

    @Override
    protected String recht() {
        return Permissions.PUNISH_UPDATE.node();
    }

    @Override
    public boolean unterstuetztScope() {
        return false;
    }

    @Override
    public void ausfuehren(BefehlsSender sender, String[] args) {
        String aktion = args == null || args.length == 0 || args[0] == null || args[0].isBlank()
                ? "check" : args[0].trim().toLowerCase(Locale.ROOT);
        String argument = args != null && args.length > 1 && args[1] != null ? args[1].trim() : "";
        switch (aktion) {
            case "check" -> pruefeAsync(sender);
            case "status" -> {
                try {
                    taskScheduler.aufgabeAsync(() -> sendeStatus(sender));
                } catch (IllegalStateException e) {
                    messageService.senden(sender, MessageKeys.UPDATE_FEHLER, Map.of("detail", kurz(e)));
                }
            }
            case "apply" -> wendeAnAsync(sender, "confirm".equalsIgnoreCase(argument), null, "");
            case "confirm" -> wendeAnAsync(sender, false, argument,
                    args.length > 2 && args[2] != null ? args[2].trim() : "");
            default -> pruefeAsync(sender);
        }
    }

    private void pruefeAsync(BefehlsSender sender) {
        if (!laeuft.compareAndSet(false, true)) {
            messageService.senden(sender, MessageKeys.UPDATE_LAEUFT_BEREITS);
            return;
        }
        try {
            taskScheduler.aufgabeAsync(() -> {
                try {
                    Quelle quelle = quelle(konfiguration);
                    HangarUpdateService.ReleaseInfo info = quelle.pruefe(httpAbruf);
                    letzteAbfrage = new Abfrage(quelle, info.version(), java.time.Instant.now());
                    String aktuell = aktuelleVersion();
                    boolean proxyVeraltet = UpdateVergleich.neuerVerfuegbar(aktuell, info.version());
                    var versionen = serverVersionen();
                    String abweichend = abweichendeServer(versionen, aktuell);
                    String fehlend = fehlendeServer(versionen, aktuell);
                    boolean vorschauMoeglich = proxyVeraltet || (!abweichend.isEmpty()
                            && UpdateJarPruefung.gleicheVersion(aktuell, info.version()));
                    Vorschau vorschau = vorschauMoeglich ? merkeVorschau(sender, quelle, info) : null;
                    if (vorschau == null) {
                        vorschauen.remove(sender.abstandsSchluessel());
                    }
                    taskScheduler.aufgabe(() -> {
                        if (proxyVeraltet) {
                            messageService.senden(sender, MessageKeys.UPDATE_VERFUEGBAR,
                                    Map.of("version", info.version(), "aktuell", aktuell, "channel", info.channel()));
                        } else if (abweichend.isEmpty() && fehlend.isEmpty()) {
                            messageService.senden(sender, MessageKeys.UPDATE_AKTUELL,
                                    Map.of("version", aktuell));
                        }
                        if (!fehlend.isEmpty()) {
                            messageService.senden(sender, MessageKeys.UPDATE_UNVOLLSTAENDIG, Map.of("detail", fehlend));
                        }
                        if (!abweichend.isEmpty()) {
                            messageService.senden(sender, MessageKeys.UPDATE_SERVER_ABWEICHEND,
                                    Map.of("version", info.version(), "aktuell", aktuell,
                                            "detail", abweichend));
                        }
                        if (vorschau != null) {
                            sendeVorschau(sender, vorschau);
                        }
                    });
                } catch (Exception e) {
                    vorschauen.remove(sender.abstandsSchluessel());
                    LOG.warn("Update-Check fehlgeschlagen.", e);
                    try {
                        taskScheduler.aufgabe(() -> messageService.senden(sender, MessageKeys.UPDATE_FEHLER,
                                Map.of("detail", kurz(e))));
                    } catch (Exception ignored) {
                        LOG.debug("Update-Fehlermeldung verworfen.", ignored);
                    }
                } finally {
                    laeuft.set(false);
                }
            });
        } catch (IllegalStateException e) {
            laeuft.set(false);
            messageService.senden(sender, MessageKeys.UPDATE_FEHLER, Map.of("detail", "Scheduler geschlossen"));
        }
    }

    private Map<String, String> serverVersionen() {
        BrueckenKanal kanal = brueckenKanal;
        if (kanal == null) {
            return Map.of("Brückenkanal", "unbekannt");
        }
        try {
            Map<String, String> versionen = kanal.bridgeVersionen();
            return versionen == null ? Map.of("Serverliste", "unbekannt") : versionen;
        } catch (Exception e) {
            LOG.debug("Bridge-Versionen konnten nicht gelesen werden.", e);
            return Map.of("Serverliste", "unbekannt");
        }
    }

    static String fehlendeServer(Map<String, String> versionen, String proxyVersion) {
        var namen = new java.util.ArrayList<String>();
        if (proxyVersion == null || proxyVersion.isBlank() || "unbekannt".equalsIgnoreCase(proxyVersion)) {
            namen.add("Proxy");
        }
        versionen.forEach((name, version) -> {
            if (version == null || version.isBlank() || "unbekannt".equalsIgnoreCase(version)) {
                namen.add(name);
            }
        });
        namen.sort(String.CASE_INSENSITIVE_ORDER);
        return String.join(", ", namen);
    }
    static String abweichendeServer(Map<String, String> versionen, String proxyVersion) {
        if (versionen == null || versionen.isEmpty()) {
            return "";
        }
        String eigen = normalisiereVersion(proxyVersion);
        if (eigen.isEmpty() || "unbekannt".equalsIgnoreCase(eigen)) {
            return "";
        }
        var teile = new java.util.ArrayList<String>();
        for (var eintrag : versionen.entrySet()) {
            String server = eintrag.getKey();
            String version = normalisiereVersion(eintrag.getValue());
            if (server == null || server.isBlank() || version.isEmpty()
                    || "unbekannt".equalsIgnoreCase(version)) {
                continue;
            }
            if (!eigen.equals(version)) {
                teile.add(server.trim() + "=" + version);
            }
        }
        teile.sort(String.CASE_INSENSITIVE_ORDER);
        return String.join(", ", teile);
    }

    private static String normalisiereVersion(String version) {
        String wert = version == null ? "" : version.trim();
        if (wert.startsWith("v") || wert.startsWith("V")) {
            return wert.substring(1);
        }
        return wert;
    }

    private void wendeAnAsync(BefehlsSender sender, boolean direkt, String bestaetigteVersion, String vorschauId) {
        if (!laeuft.compareAndSet(false, true)) {
            messageService.senden(sender, MessageKeys.UPDATE_LAEUFT_BEREITS);
            return;
        }
        try {
            taskScheduler.aufgabeAsync(() -> {
                try {
                    Quelle quelle = quelle(konfiguration);
                    var http = httpAbruf;
                    pruefeAusfuehrung(sender, quelle);
                    Vorschau vorschau = bestaetigteVersion == null ? null
                            : liesVorschau(sender, bestaetigteVersion, vorschauId);
                    HangarUpdateService.ReleaseInfo info = quelle.pruefe(http);
                    pruefeAusfuehrung(sender, quelle);
                    letzteAbfrage = new Abfrage(quelle, info.version(), java.time.Instant.now());
                    String aktuell = aktuelleVersion();
                    boolean proxyUpdate = UpdateVergleich.neuerVerfuegbar(aktuell, info.version());
                    if (!proxyUpdate && !UpdateJarPruefung.gleicheVersion(aktuell, info.version())) {
                        vorschauen.remove(sender.abstandsSchluessel());
                        if (vorschau != null) {
                            throw new IllegalStateException("Das vorgesehene Update ist nicht mehr verfügbar. "
                                    + "Erneut /punish-update check ausführen.");
                        }
                    taskScheduler.aufgabe(() -> messageService.senden(sender, MessageKeys.UPDATE_PUSH_FERTIG,
                            Map.of("version", info.version(), "detail", "Proxy " + aktuell
                                    + " bleibt installiert. Kein Rückschritt. Backend-Stand mit /punish-update status prüfen.")));
                        return;
                    }
                    boolean geaendert = vorschau != null
                            && (!quelle.equals(vorschau.quelle()) || !info.equals(vorschau.release()));
                    if (geaendert || (vorschau == null && !direkt && bestaetigungNoetig())) {
                        Vorschau neu = merkeVorschau(sender, quelle, info);
                        taskScheduler.aufgabe(() -> {
                            if (geaendert) {
                                messageService.senden(sender, MessageKeys.UPDATE_FEHLER,
                                        Map.of("detail", "Das Update-Angebot hat sich seit der Vorschau geändert."));
                            }
                            sendeVorschau(sender, neu);
                        });
                        return;
                    }
                    taskScheduler.aufgabe(() -> messageService.senden(sender, MessageKeys.UPDATE_START));
                    Map<String, byte[]> downloads = ladeGepruefteArtefakte(info, http);
                    pruefeAusfuehrung(sender, quelle);
                    if (vorschau != null && vorschau.abgelaufen()) {
                        throw new IllegalStateException("Update-Vorschau ist abgelaufen. Erneut /punish-update check ausführen.");
                    }
                    if (proxyUpdate) {
                        ersetzeEigeneJar(downloads.get("velocity"), info.version(), aktuell);
                    } else {
                        Path jar = eigeneJarFallsVorhanden();
                        if (jar != null) {
                            ProxyUpdateStaging.pruefeVorVerteilung(jar, info.version());
                        }
                    }
                    vorschauen.remove(sender.abstandsSchluessel());
                    UpdateVerteilung verteilung = updateVerteilung;
                    BrueckenKanal kanal = brueckenKanal;
                    if (verteilung != null) {
                        verteilung.legeAb(info.version(), downloads.get("bridge"), downloads.get("bridge-1.21"));
                        try {
                            taskScheduler.aufgabe(() -> messageService.senden(sender, MessageKeys.UPDATE_PUSH_LAUFEND,
                                    Map.of("version", info.version())));
                        } catch (Exception ignored) {
                            LOG.debug("Push-Startmeldung verworfen.", ignored);
                        }
                        if (kanal != null) {
                            verteilung.pushAnAlle(kanal);
                        }
                    }
                    String installiert = info.version();
                    taskScheduler.aufgabe(() -> messageService.senden(sender, !proxyUpdate
                                    ? MessageKeys.UPDATE_PUSH_FERTIG : startHookAktiv()
                                    ? MessageKeys.UPDATE_INSTALLATION_VORGEMERKT : MessageKeys.UPDATE_START_HOOK_FEHLT,
                            Map.of("version", installiert, "detail", "Proxy bereits aktuell; Backend-Verteilung angestoßen.")));
                } catch (Exception e) {
                    LOG.warn("Update-Apply fehlgeschlagen.", e);
                    try {
                        taskScheduler.aufgabe(() -> messageService.senden(sender, MessageKeys.UPDATE_FEHLER,
                                Map.of("detail", kurz(e))));
                    } catch (Exception ignored) {
                        LOG.debug("Update-Fehlermeldung verworfen.", ignored);
                    }
                } finally {
                    laeuft.set(false);
                }
            });
        } catch (IllegalStateException e) {
            laeuft.set(false);
            messageService.senden(sender, MessageKeys.UPDATE_FEHLER, Map.of("detail", "Scheduler geschlossen"));
        }
    }

    private Vorschau merkeVorschau(BefehlsSender sender, Quelle quelle, HangarUpdateService.ReleaseInfo info) {
        vorschauen.values().removeIf(Vorschau::abgelaufen);
        vorschauen.remove(sender.abstandsSchluessel());
        if (vorschauen.size() >= MAX_VORSCHAUEN) {
            vorschauen.pollFirstEntry();
        }
        var vorschau = new Vorschau(quelle, info, UUID.randomUUID(), System.nanoTime());
        vorschauen.put(sender.abstandsSchluessel(), vorschau);
        return vorschau;
    }

    private Vorschau liesVorschau(BefehlsSender sender, String version, String id) {
        Vorschau vorschau = vorschauen.get(sender.abstandsSchluessel());
        if (vorschau == null || vorschau.abgelaufen()
                || !((version.isEmpty() && id.isEmpty())
                || (UpdateJarPruefung.gleicheVersion(version, vorschau.release().version())
                && vorschau.id().toString().equals(id)))) {
            throw new IllegalStateException("Diese Update-Vorschau ist nicht mehr gültig. "
                    + "Erneut /punish-update check ausführen.");
        }
        return vorschau;
    }

    private static void sendeVorschau(BefehlsSender sender, Vorschau vorschau) {
        String version = vorschau.release().version();
        String befehl = "/punish-update confirm " + version + " " + vorschau.id();
        sender.nachricht(Component.text("Update auf " + version + " bestätigen", NamedTextColor.YELLOW)
                .clickEvent(ClickEvent.runCommand(befehl))
                .append(Component.text(" oder /punish-update confirm eingeben.", NamedTextColor.GRAY)));
    }

    private void pruefeAusfuehrung(BefehlsSender sender, Quelle quelle) {
        if (!sender.hatRecht(recht())) {
            throw new IllegalStateException("Die Berechtigung für das Update fehlt.");
        }
        if (!quelle.equals(quelle(konfiguration))) {
            throw new IllegalStateException("Die Update-Quelle hat sich geändert. Erneut /punish-update check ausführen.");
        }
    }

    private static Map<String, byte[]> ladeGepruefteArtefakte(HangarUpdateService.ReleaseInfo info,
                                                            HangarUpdateService.HttpAbruf http) throws Exception {
        Map<String, byte[]> downloads = new LinkedHashMap<>();
        var zuordnung = new ArtefaktZuordnung();
        for (var artefakt : info.downloads()) {
            String variante = zuordnung.nimm(artefakt);
            if (downloads.containsKey(variante)) {
                throw new IOException("Doppeltes Update-Artefakt für " + variante + ".");
            }
            byte[] daten = http.ladeBytes(artefakt.url(), MAX_JAR_BYTES);
            if (daten == null || daten.length < 1 || daten.length > MAX_JAR_BYTES
                    || !UpdateVerteilung.hashStill(daten).equalsIgnoreCase(artefakt.sha256())) {
                throw new IOException("SHA-256 oder Größe des Downloads stimmt nicht (" + variante + ").");
            }
            UpdateJarPruefung.pruefe(daten, variante, info.version());
            downloads.put(variante, daten);
        }
        if (downloads.size() != 3) {
            throw new IOException("Das GitHub-Release enthält unvollständige Update-Artefakte.");
        }
        return downloads;
    }

    private void sendeStatus(BefehlsSender sender) {
        String aktuell = aktuelleVersion();
        var abfrage = letzteAbfrage;
        var quelle = quelle(konfiguration);
        String remote = abfrage == null || !quelle.equals(abfrage.quelle()) ? "unbekannt"
                : abfrage.version() + " (" + abfrage.zeit() + ")";
        Map<String, BridgeMeldungen.Ansicht> bruecken = Map.of();
        Map<String, String> quittungen = Map.of();
        BrueckenKanal kanal = brueckenKanal;
        if (kanal != null) {
            try {
                bruecken = kanal.bridgeStaende();
            } catch (Exception e) {
                LOG.debug("Bridge-Stand konnte nicht gelesen werden.", e);
            }
        }
        UpdateVerteilung verteilung = updateVerteilung;
        if (verteilung != null) {
            try {
                quittungen = verteilung.status();
            } catch (Exception e) {
                LOG.debug("Update-Quittungen konnten nicht gelesen werden.", e);
            }
        }
        StringBuilder detail = new StringBuilder("Proxy=").append(aktuell)
                .append(", Quelle=").append(quelle.repository()).append(" (").append(quelle.kanal()).append(")")
                .append(", Proxy-Start-Hook=").append(startHookAktiv() ? "aktiv" : "fehlt")
                .append(", Proxy-Auftrag=").append(pendingStatus());
        if (!bruecken.isEmpty()) {
            var teile = new java.util.ArrayList<String>();
            for (var eintrag : bruecken.entrySet()) {
                var stand = eintrag.getValue();
                teile.add(eintrag.getKey() + "=" + stand.version() + " [" + stand.variante() + ", "
                        + stand.detail() + "]");
            }
            teile.sort(String.CASE_INSENSITIVE_ORDER);
            detail.append(", ").append(String.join(", ", teile));
        } else {
            detail.append(", kein Backend-Stand verfügbar");
        }
        if (!quittungen.isEmpty()) {
            detail.append(", Verteilung=").append(quittungen);
        }
        taskScheduler.aufgabe(() -> messageService.senden(sender, MessageKeys.UPDATE_PUSH_FERTIG,
                Map.of("version", remote, "detail", detail.toString())));
    }

    static HangarUpdateService.ReleaseInfo pruefeGithub(VelocityKonfiguration config,
                                                        HangarUpdateService.HttpAbruf http) throws Exception {
        return quelle(config).pruefe(http);
    }

    private static Quelle quelle(VelocityKonfiguration config) {
        return new Quelle(config.updateGithubRepository(), config.updateChannel());
    }

    private String aktuelleVersion() {
        try {
            String geliefert = versionLieferant.get();
            if (geliefert != null && !geliefert.isBlank()) {
                return PluginVersion.tryParse(geliefert).map(PluginVersion::voll).orElse(geliefert.trim());
            }
        } catch (Exception e) {
            LOG.debug("Versionsabfrage fehlgeschlagen.", e);
        }
        return "unbekannt";
    }

    private boolean bestaetigungNoetig() {
        try {
            return konfiguration.updateBestaetigungFuerApply();
        } catch (Exception e) {
            return true;
        }
    }

    static final class ArtefaktZuordnung {

        String nimm(HangarUpdateService.Artefakt artefakt) {
            if (artefakt == null) {
                throw new IllegalStateException("Update abgelehnt: Artefakt ohne Plattform.");
            }
            String plattform = artefakt.plattform() == null ? ""
                    : artefakt.plattform().trim().toUpperCase(Locale.ROOT);
            if ("VELOCITY".equals(plattform)) {
                return "velocity";
            }
            if ("BRIDGE".equals(plattform) || "BRIDGE-1.21".equals(plattform)) {
                return plattform.toLowerCase(Locale.ROOT);
            }
            throw new IllegalStateException("Update abgelehnt: unbekannte Plattform '"
                    + (artefakt.plattform() == null ? "" : artefakt.plattform().trim()) + "'.");
        }
    }

    private static void ersetzeEigeneJar(byte[] daten, String version, String aktuell) throws Exception {
        Path jar = eigeneJarFallsVorhanden();
        if (jar == null) {
            throw new IOException("Eigene Plugin-JAR nicht gefunden.");
        }
        Path bereit = ProxyUpdateStaging.bereiteVor(jar, daten, version, aktuell);
        LOG.info("Velocity-Update {} für den nächsten Start vorgemerkt ({}). "
                + "Startbefehl: 'sh plugins/update-pending/apply-update.sh java ...'.", version, bereit);
    }

    static void richteStartHookEin() {
        try {
            Path jar = eigeneJarFallsVorhanden();
            if (jar != null) {
                ProxyUpdateStaging.richteStartHookEin(jar.getParent());
            }
        } catch (Exception e) {
            LOG.warn("Start-Hook für automatische Proxy-Updates konnte nicht eingerichtet werden.", e);
        }
    }

    private static boolean startHookAktiv() {
        return "1".equals(System.getenv("PUNISH_UPDATE_START_HOOK"));
    }

    private static Path eigeneJarFallsVorhanden() throws Exception {
        var quelle = VelocityUpdateBefehl.class.getProtectionDomain().getCodeSource();
        if (quelle == null || quelle.getLocation() == null) {
            throw new IOException("Eigene JAR-Position unbekannt.");
        }
        Path jar = Path.of(quelle.getLocation().toURI()).toAbsolutePath();
        if (Files.isDirectory(jar) && !jar.getFileName().toString().endsWith(".jar")) {
            return null;
        }
        if (!Files.isRegularFile(jar, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || !jar.getFileName().toString().endsWith(".jar")) {
            throw new IOException("Eigene Plugin-JAR nicht gefunden.");
        }
        return jar;
    }

    private static String pendingStatus() {
        try {
            Path jar = eigeneJarFallsVorhanden();
            return jar == null ? "unbekannt" : ProxyUpdateStaging.pendingStatus(jar);
        } catch (Exception e) {
            LOG.debug("Proxy-Auftrag konnte nicht verifiziert werden.", e);
            return "gesperrt (" + e.getMessage() + ")";
        }
    }

    private static String kurz(Exception e) {
        String meldung = e == null ? "" : String.valueOf(e.getMessage());
        if (meldung.isBlank()) {
            return e == null ? "unbekannt" : e.getClass().getSimpleName();
        }
        return meldung.length() > 160 ? meldung.substring(0, 160) : meldung;
    }

    @Override
    public List<String> vervollstaendigen(BefehlsSender sender, String[] args) {
        if (args == null || args.length <= 1) {
            String prefix = args == null || args.length == 0 || args[0] == null ? "" : args[0].trim().toLowerCase(Locale.ROOT);
            return filtere(List.of("check", "apply", "confirm", "status"), prefix);
        }
        if (args.length == 2 && "apply".equalsIgnoreCase(args[0].trim())) {
            return filtere(List.of("confirm"), args[1] == null ? "" : args[1].trim().toLowerCase(Locale.ROOT));
        }
        return List.of();
    }
}

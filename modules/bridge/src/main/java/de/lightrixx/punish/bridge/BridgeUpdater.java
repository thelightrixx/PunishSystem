package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.update.GithubUpdateService;
import de.lightrixx.punish.update.HangarUpdateService;
import de.lightrixx.punish.update.UpdateJarPruefung;
import de.lightrixx.punish.update.UpdateVergleich;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public final class BridgeUpdater {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(BridgeUpdater.class);
    private final String aktuelleVersion;
    private final String variante;
    private final JarEmpfaenger empfaenger;
    private final HangarUpdateService.HttpAbruf http;
    private String letzterFehler;
    private volatile boolean geschlossen;

    public BridgeUpdater(String aktuelleVersion, String variante, JarEmpfaenger empfaenger,
                         HangarUpdateService.HttpAbruf http) {
        this.aktuelleVersion = Objects.requireNonNull(aktuelleVersion, "Die Version darf nicht null sein.");
        if (!Protokoll.UPDATE_VARIANTEN.contains(Objects.requireNonNull(variante, "Die Variante darf nicht null sein."))) {
            throw new IllegalArgumentException("Unbekannte Bridge-Variante.");
        }
        this.variante = variante;
        this.empfaenger = Objects.requireNonNull(empfaenger, "Der Empfänger darf nicht null sein.");
        empfaenger.geladen(aktuelleVersion);
        this.http = Objects.requireNonNull(http, "Der HTTP-Abruf darf nicht null sein.");
    }

    public synchronized Optional<String> pruefeUndLade(String repository) throws Exception {
        if (geschlossen) {
            return Optional.empty();
        }
        var release = GithubUpdateService.pruefe(repository, false, http);
        if (!UpdateVergleich.neuerVerfuegbar(aktuelleVersion, release.version())) {
            return Optional.empty();
        }
        var artefakt = release.downloads().stream()
                .filter(a -> variante.equals(a.plattform().toLowerCase(Locale.ROOT)))
                .findFirst().orElseThrow(() -> new IllegalStateException("Bridge-Variante fehlt im Release: " + variante));
        if (!empfaenger.downloadNoetig(variante, release.version(), artefakt.sha256())) {
            return Optional.empty();
        }
        byte[] daten = http.ladeBytes(artefakt.url(), Protokoll.MAX_UPDATE_DATEI_BYTES);
        if (geschlossen) {
            return Optional.empty();
        }
        if (daten == null || daten.length < 1 || daten.length > Protokoll.MAX_UPDATE_DATEI_BYTES
                || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(daten))
                        .equalsIgnoreCase(artefakt.sha256())) {
            throw new IllegalStateException("SHA-256 oder Größe des Bridge-Downloads stimmt nicht (" + variante + ").");
        }
        UpdateJarPruefung.pruefe(daten, variante, release.version());
        if (geschlossen) {
            return Optional.empty();
        }
        empfaenger.stelleBereit(variante, release.version(), daten, artefakt.sha256());
        return Optional.of(release.version());
    }

    public void pruefeMitLog(String repository) {
        try {
            var version = pruefeUndLade(repository);
            if (letzterFehler != null) {
                LOG.info("Backend-Update-Prüfung wieder erreichbar.");
                letzterFehler = null;
            }
            version.ifPresent(v -> LOG.info("Bridge-Update {} ({}) per HTTPS für den nächsten Neustart vorgemerkt.", v, variante));
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            String fehler = e.getClass().getName() + ": " + e.getMessage();
            if (!geschlossen && !fehler.equals(letzterFehler)) {
                LOG.warn("Backend-Update-Prüfung fehlgeschlagen: {}. Automatischer Wiederholungsversuch folgt.", e.getMessage());
                LOG.debug("Backend-Update-Details.", e);
                letzterFehler = fehler;
            }
        }
    }

    public void schliessen() {
        geschlossen = true;
    }
}

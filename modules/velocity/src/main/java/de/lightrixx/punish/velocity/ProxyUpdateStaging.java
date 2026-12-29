package de.lightrixx.punish.velocity;

import de.lightrixx.punish.update.UpdateJarPruefung;
import de.lightrixx.punish.update.UpdateVergleich;
import de.lightrixx.punish.util.PluginVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

final class ProxyUpdateStaging {

    private static final Logger LOG = LoggerFactory.getLogger(ProxyUpdateStaging.class);
    private static final String FORMAT = "punish-update-v2";

    private ProxyUpdateStaging() {
    }

    static Path bereiteVor(Path jar, byte[] daten, String version, String laufendeVersion) throws IOException {
        jar = jar.toAbsolutePath().normalize();
        String ziel = jar.getFileName().toString();
        if (!jarName(ziel) || !Files.isRegularFile(jar, NOFOLLOW_LINKS)) {
            throw new IOException("Ungültige Position der installierten Velocity-JAR.");
        }
        String kandidatVersion = PluginVersion.tryParse(version).map(PluginVersion::voll).orElse("");
        if (ungueltigesVersionsToken(kandidatVersion)) {
            throw new IOException("Keine gültige Velocity-Update-Version.");
        }
        UpdateJarPruefung.pruefe(daten, "velocity", kandidatVersion);
        Path ordner = updateOrdner(jar.getParent());
        Path sperre = ordner.resolve("install.lock");
        try {
            Files.createDirectory(sperre);
        } catch (FileAlreadyExistsException e) {
            throw new IOException("Proxy-Auftrag ist gesperrt (update-pending/install.lock).", e);
        }
        try (var ignoriert = new Installationssperre(sperre)) {
            String basisHash = hash(jar);
            String basisVersion = UpdateJarPruefung.liesVersion(jar, "velocity");
            if (ungueltigesVersionsToken(basisVersion) || !UpdateJarPruefung.gleicheVersion(basisVersion, laufendeVersion)
                    || !UpdateVergleich.neuerVerfuegbar(basisVersion, kandidatVersion)) {
                throw new IOException("Installierte Velocity-JAR passt nicht zur laufenden Version "
                        + laufendeVersion + " oder ist bereits auf einem neueren Stand.");
            }
            String kandidatHash = UpdateVerteilung.hashStill(daten);
            var neu = new Auftrag(ziel, basisVersion, basisHash, kandidatVersion, kandidatHash);
            Path marker = ordner.resolve("install.txt");
            Path bereit = ordner.resolve(neu.kandidat());
            List<String> zeilen = liesMarker(marker);
            Path vorherigerKandidat = pruefeVorhandenenAuftrag(zeilen, ordner, neu);
            if (bereit.equals(vorherigerKandidat)) {
                pruefeDatei(jar, basisHash);
                schreibeHook(ordner);
                return bereit;
            }

            schreibeHook(ordner);
            if (Files.exists(bereit, NOFOLLOW_LINKS)) {
                pruefeDatei(bereit, kandidatHash);
            } else {
                schreibeAtomar(bereit, daten, kandidatHash);
            }
            pruefeDatei(jar, basisHash);
            schreibeAtomar(marker, neu.serialisiere().getBytes(StandardCharsets.UTF_8), null);
            if (vorherigerKandidat != null) {
                try {
                    Files.deleteIfExists(vorherigerKandidat);
                } catch (IOException e) {
                    LOG.warn("Früherer Proxy-Kandidat {} konnte nicht entfernt werden.", vorherigerKandidat, e);
                }
            }
            return bereit;
        }
    }

    private record Installationssperre(Path pfad) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            Files.delete(pfad);
        }
    }

    private static Path pruefeVorhandenenAuftrag(List<String> zeilen, Path ordner, Auftrag neu)
            throws IOException {
        if (zeilen.isEmpty()) {
            return null;
        }
        if (zeilen.size() == 3 && neu.ziel().equals(zeilen.get(0)) && jarName(zeilen.get(1))
                && zeilen.get(1).startsWith("PunishSystemVelocity-")
                && zeilen.get(1).endsWith("-velocity.jar") && !neu.kandidat().equals(zeilen.get(1))
                && neu.hash().equals(zeilen.get(2))) {
            // Ein Altauftrag hat keine Ausgangsidentität. Übernehmen erst nach explizitem Apply
            // mit exakt dem erneut verifizierten Release und der dazu passenden alten Nutzdatei.
            Path alterKandidat = ordner.resolve(zeilen.get(1));
            pruefeDatei(alterKandidat, neu.hash());
            return alterKandidat;
        }
        Auftrag alt = Auftrag.lies(zeilen);
        if (!alt.ziel().equals(neu.ziel()) || !alt.basisHash().equals(neu.basisHash())
                || !UpdateJarPruefung.gleicheVersion(alt.basisVersion(), neu.basisVersion())) {
            throw blockiert("Ausgangs-JAR wurde seit der Vormerkung geändert.");
        }
        Path alterKandidat = ordner.resolve(alt.kandidat());
        pruefeDatei(alterKandidat, alt.hash());
        if (!neu.equals(alt) && !UpdateVergleich.neuerVerfuegbar(alt.version(), neu.version())) {
            throw blockiert("Version " + alt.version() + " ist bereits vorgemerkt.");
        }
        return alterKandidat;
    }

    static void pruefeVorVerteilung(Path jar, String version) throws IOException {
        Path ordner = jar.getParent().resolve("update-pending");
        Auftrag auftrag = liesAktuellenAuftrag(jar, ordner);
        if (auftrag != null && !UpdateJarPruefung.gleicheVersion(version, auftrag.version())) {
            throw blockiert("Ein abweichender Proxy-Auftrag für " + auftrag.version() + " liegt vor.");
        }
    }

    static String pendingStatus(Path jar) throws IOException {
        Path ordner = jar.getParent().resolve("update-pending");
        Auftrag auftrag = liesAktuellenAuftrag(jar, ordner);
        if (auftrag == null) {
            return "kein Auftrag";
        }
        return auftrag.version() + " für " + auftrag.ziel();
    }

    private static Auftrag liesAktuellenAuftrag(Path jar, Path ordner) throws IOException {
        if (Files.notExists(ordner, NOFOLLOW_LINKS)) {
            return null;
        }
        if (!Files.isDirectory(ordner, NOFOLLOW_LINKS)) {
            throw new IOException("update-pending ist kein regulärer Ordner.");
        }
        if (Files.exists(ordner.resolve("install.lock"), NOFOLLOW_LINKS)) {
            throw new IOException("Proxy-Auftrag ist gesperrt (update-pending/install.lock).");
        }
        var zeilen = liesMarker(ordner.resolve("install.txt"));
        if (zeilen.isEmpty()) {
            return null;
        }
        var auftrag = Auftrag.lies(zeilen);
        if (!auftrag.ziel().equals(jar.getFileName().toString()) || !Files.isRegularFile(jar, NOFOLLOW_LINKS)) {
            throw blockiert("Ziel-JAR fehlt oder wurde umbenannt.");
        }
        String installiert = hash(jar);
        if (!auftrag.hash().equals(installiert)) {
            if (!auftrag.basisHash().equals(installiert)) {
                throw blockiert("Ausgangs-JAR wurde seit der Vormerkung geändert.");
            }
            pruefeDatei(ordner.resolve(auftrag.kandidat()), auftrag.hash());
        }
        return auftrag;
    }

    private static List<String> liesMarker(Path marker) throws IOException {
        if (Files.notExists(marker, NOFOLLOW_LINKS)) {
            return List.of();
        }
        if (!Files.isRegularFile(marker, NOFOLLOW_LINKS) || Files.size(marker) > 4096) {
            throw blockiert("Installationsauftrag ist beschädigt.");
        }
        var zeilen = Files.readAllLines(marker);
        if (zeilen.isEmpty()) {
            throw blockiert("Installationsauftrag ist leer.");
        }
        return zeilen;
    }

    private static IOException blockiert(String grund) {
        return new IOException(grund + " Zum Auflösen update-pending/install.txt prüfen und gezielt verschieben.");
    }

    private record Auftrag(String ziel, String basisVersion, String basisHash, String version, String hash) {
        String kandidat() {
            return "PunishSystemVelocity-" + version + "-" + hash + "-velocity.jar";
        }

        String serialisiere() {
            return String.join("\n", FORMAT, "velocity", ziel, basisVersion, basisHash, version, kandidat(), hash, "");
        }

        static Auftrag lies(List<String> zeilen) throws IOException {
            if (zeilen.size() != 8 || !FORMAT.equals(zeilen.get(0)) || !"velocity".equals(zeilen.get(1))) {
                throw blockiert("Alter oder ungültiger Proxy-Auftrag.");
            }
            var auftrag = new Auftrag(zeilen.get(2), zeilen.get(3), zeilen.get(4), zeilen.get(5), zeilen.get(7));
            if (!jarName(auftrag.ziel()) || ungueltigesVersionsToken(auftrag.basisVersion()) || ungueltigesVersionsToken(auftrag.version())
                    || !auftrag.basisHash().matches("[0-9a-f]{64}") || !auftrag.hash().matches("[0-9a-f]{64}")
                    || !auftrag.kandidat().equals(zeilen.get(6))
                    || !UpdateVergleich.neuerVerfuegbar(auftrag.basisVersion(), auftrag.version())) {
                throw blockiert("Ungültige Daten im Proxy-Auftrag.");
            }
            return auftrag;
        }
    }

    private static boolean ungueltigesVersionsToken(String version) {
        return !version.matches("v[A-Za-z0-9.+-]{1,63}") || !PluginVersion.istGueltig(version);
    }

    private static boolean jarName(String name) {
        return !name.startsWith(".") && name.endsWith(".jar") && name.length() <= 255
                && name.chars().noneMatch(c -> c == '/' || c == '\\' || Character.isISOControl(c));
    }

    private static Path updateOrdner(Path plugins) throws IOException {
        Path ordner = plugins.resolve("update-pending");
        Files.createDirectories(ordner);
        if (!Files.isDirectory(ordner, NOFOLLOW_LINKS)) {
            throw new IOException("update-pending ist kein regulärer Ordner.");
        }
        return ordner;
    }

    static void richteStartHookEin(Path plugins) throws IOException {
        schreibeHook(updateOrdner(plugins));
    }

    private static void pruefeDatei(Path datei, String erwartet) throws IOException {
        if (!Files.isRegularFile(datei, NOFOLLOW_LINKS) || !erwartet.equals(hash(datei))) {
            throw new IOException("Datei fehlt oder SHA-256 stimmt nicht: " + datei.getFileName());
        }
    }

    private static String hash(Path datei) throws IOException {
        try (var in = new DigestInputStream(Files.newInputStream(datei, NOFOLLOW_LINKS),
                MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(in.getMessageDigest().digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 ist nicht verfügbar.", e);
        }
    }

    private static void schreibeAtomar(Path ziel, byte[] daten, String erwartet) throws IOException {
        Path teil = Files.createTempFile(ziel.getParent(), ".punish-update-", ".part");
        try {
            try (var kanal = FileChannel.open(teil, WRITE)) {
                var puffer = ByteBuffer.wrap(daten);
                while (puffer.hasRemaining()) {
                    if (kanal.write(puffer) == 0) {
                        throw new IOException("Kein Schreibfortschritt bei " + ziel.getFileName());
                    }
                }
                kanal.force(true);
            }
            if (erwartet != null) {
                pruefeDatei(teil, erwartet);
            }
            Files.move(teil, ziel, REPLACE_EXISTING, ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(teil);
        }
    }

    private static void schreibeHook(Path ordner) throws IOException {
        schreibeAtomar(ordner.resolve("apply-update.sh"), START_HOOK.getBytes(StandardCharsets.UTF_8), null);
    }

    private static final String START_HOOK = """
            #!/bin/sh
            set -eu
            start_ordner=$PWD
            cd -- "$(dirname -- "$0")"
            fehler() {
                printf '%s\\n' "[PunishSystem] Update abgebrochen: $*" >&2
                exit 1
            }
            starte_proxy() {
                rmdir -- install.lock
                trap - 0 HUP INT TERM
                cd -- "$start_ordner"
                [ "$#" -gt 0 ] || exit 0
                export PUNISH_UPDATE_START_HOOK=1
                exec "$@"
            }
            mkdir -- install.lock || fehler 'Proxy-Auftrag gesperrt. install.lock erst nach Ende aller Update-Prozesse aufloesen.'
            trap 'rmdir -- install.lock' 0
            trap 'exit 1' HUP INT TERM
            [ ! -L install.txt ] || fehler 'Installationsauftrag ist ein Symlink.'
            [ -e install.txt ] || starte_proxy "$@"
            [ -f install.txt ] || fehler 'Installationsauftrag ist keine normale Datei.'
            {
                IFS= read -r format || fehler 'Leerer Installationsauftrag.'
                [ "$format" = 'punish-update-v2' ] ||
                    fehler 'Altauftrag ohne Ausgangsidentitaet. Dasselbe Release erneut vormerken oder update-pending/install.txt gezielt verschieben.'
                IFS= read -r modul && IFS= read -r ziel && IFS= read -r basis_version &&
                    IFS= read -r basis_hash && IFS= read -r version && IFS= read -r bereit &&
                    IFS= read -r hash || fehler 'Unvollstaendiger Installationsauftrag.'
                rest=
                if IFS= read -r rest || [ -n "$rest" ]; then
                    fehler 'Ungueltiger Installationsauftrag.'
                fi
            } < install.txt
            [ "$modul" = velocity ] || fehler 'Ungueltige Plattform.'
            for name in "$ziel" "$bereit"; do
                case "$name" in
                    ''|.*|*/*|*\\\\*) fehler 'Ungueltiger JAR-Dateiname.' ;;
                    *.jar) ;;
                    *) fehler 'Ungueltiger JAR-Dateiname.' ;;
                esac
            done
            for nummer in "$basis_version" "$version"; do
                case "$nummer" in
                    *[!A-Za-z0-9.+-]*) fehler 'Ungueltige Version.' ;;
                    v?*) ;;
                    *) fehler 'Ungueltige Version.' ;;
                esac
            done
            for summe in "$basis_hash" "$hash"; do
                [ "${#summe}" -eq 64 ] || fehler 'Ungueltige SHA-256-Pruefsumme.'
                case "$summe" in *[!0-9a-f]*) fehler 'Ungueltige SHA-256-Pruefsumme.' ;; esac
            done
            [ "$bereit" = "PunishSystemVelocity-$version-$hash-velocity.jar" ] ||
                fehler 'Update-Datei gehoert nicht zum Auftrag.'
            pruefe_hash() {
                [ -f "$1" ] && [ ! -L "$1" ] || return 1
                ist=$(sha256sum -- "$1") || return 1
                [ "${ist%% *}" = "$2" ]
            }
            sicherung=previous.jar.bak
            puffer=".previous-$basis_hash-$hash.part"
            tausch="../.punish-update-$hash.part"
            [ ! -L "$sicherung" ] && { [ ! -e "$sicherung" ] || [ -f "$sicherung" ]; } ||
                fehler 'Sicherung ist keine normale Datei.'
            if ! pruefe_hash "../$ziel" "$hash"; then
                pruefe_hash "../$ziel" "$basis_hash" ||
                    fehler 'Ausgangs-JAR geaendert. update-pending/install.txt pruefen und gezielt verschieben.'
                pruefe_hash "$bereit" "$hash" || fehler 'Vorgemerkte Update-Datei fehlt oder SHA-256 stimmt nicht.'
                [ ! -L "$puffer" ] && { [ ! -e "$puffer" ] || [ -f "$puffer" ]; } ||
                    fehler 'Temporaere Sicherung ist keine normale Datei.'
                if ! pruefe_hash "$puffer" "$basis_hash"; then
                    cp -- "../$ziel" "$puffer" || fehler 'Ausgangs-JAR konnte nicht gesichert werden.'
                fi
                [ ! -L "$tausch" ] && { [ ! -e "$tausch" ] || [ -f "$tausch" ]; } ||
                    fehler 'Temporaere Update-Datei ist keine normale Datei.'
                if ! pruefe_hash "$tausch" "$hash"; then
                    cp -- "$bereit" "$tausch" || fehler 'Update-JAR konnte nicht kopiert werden.'
                fi
                pruefe_hash "$tausch" "$hash" || fehler 'Kopierte Update-JAR stimmt nicht mit dem Auftrag ueberein.'
                pruefe_hash "$puffer" "$basis_hash" && pruefe_hash "../$ziel" "$basis_hash" ||
                    fehler 'Ausgangs-JAR wurde waehrend der Sicherung geaendert.'
                # Der letzte Tausch bleibt im selben Verzeichnis, auch bei separat eingebundenem update-pending.
                mv -fT -- "$tausch" "../$ziel" || fehler 'Proxy-JAR konnte nicht ausgetauscht werden.'
                pruefe_hash "../$ziel" "$hash" || fehler 'Ausgetauschte Proxy-JAR stimmt nicht mit dem Auftrag ueberein.'
            fi
            if [ -e "$puffer" ] || [ -L "$puffer" ]; then
                pruefe_hash "$puffer" "$basis_hash" || fehler 'Temporaere Sicherung stimmt nicht mit dem Auftrag ueberein.'
                mv -fT -- "$puffer" "$sicherung" || fehler 'Sicherung konnte nicht uebernommen werden.'
            fi
            if pruefe_hash "$bereit" "$hash"; then
                rm -- "$bereit"
            fi
            rm -- install.txt
            printf '%s\\n' '[PunishSystem] Proxy-JAR stimmt mit dem Update-Auftrag ueberein.'
            starte_proxy "$@"
            """;
}

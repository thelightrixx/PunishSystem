package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.UpdateTransfer;
import de.lightrixx.punish.update.UpdateJarPruefung;
import de.lightrixx.punish.update.UpdateVergleich;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class JarEmpfaenger {

    private static final Logger LOG = LoggerFactory.getLogger(JarEmpfaenger.class);
    private static final long FRIST = TimeUnit.SECONDS.toNanos(90);

    private static final java.util.regex.Pattern VARIANTE_MUSTER =
            java.util.regex.Pattern.compile("[a-z0-9.-]{1,32}");
    private static final java.util.regex.Pattern VERSION_MUSTER =
            java.util.regex.Pattern.compile("[A-Za-z0-9._+~-]{1,64}");

    public interface Rueckmeldung {
        void quittung(String variante, String version, boolean erfolg);

        void standMelden();
    }

    private record Auftrag(Protokoll.UpdateMeta meta, UpdateTransfer id, Object bindung, Rueckmeldung antwort) {
        void melde(boolean erfolg) {
            try {
                antwort.quittung(meta.variante(), meta.version(), erfolg);
                if (erfolg) {
                    antwort.standMelden();
                }
            } catch (RuntimeException e) {
                LOG.warn("Rückmeldung für Update {} fehlgeschlagen.", meta.version(), e);
            }
        }
    }

    private static final class Transfer {
        final Auftrag auftrag;
        final Path teil;
        final OutputStream ausgabe;
        long geschrieben;
        int erwartet;
        long frist;
        Thread waechter;

        Transfer(Auftrag auftrag, Path teil, OutputStream ausgabe) {
            this.auftrag = auftrag;
            this.teil = teil;
            this.ausgabe = ausgabe;
            this.frist = System.nanoTime() + FRIST;
        }

        boolean passt(String variante, UpdateTransfer id, Object bindung) {
            return auftrag.bindung() == bindung && Objects.equals(auftrag.id(), id)
                    && auftrag.meta().variante().equals(variante);
        }
    }

    private final UpdateAblage ablage;
    private final Rueckmeldung rueckmeldung;
    private Supplier<Object> sitzung;
    private Transfer aktiv;

    public JarEmpfaenger(File updateOrdner, Rueckmeldung rueckmeldung) {
        this(updateOrdner, "", rueckmeldung);
    }

    public JarEmpfaenger(File updateOrdner, String jarDateiname, Rueckmeldung rueckmeldung) {
        this(updateOrdner, jarDateiname, "", rueckmeldung);
    }

    public JarEmpfaenger(File updateOrdner, String jarDateiname, String jarVariante, Rueckmeldung rueckmeldung) {
        this(updateOrdner, jarDateiname, jarVariante, null, null, rueckmeldung);
    }

    JarEmpfaenger(File updateOrdner, String jarDateiname, String jarVariante,
                  Path aktiveDatei, Path pluginOrdner, Rueckmeldung rueckmeldung) {
        Objects.requireNonNull(updateOrdner, "Der Update-Ordner darf nicht null sein.");
        Objects.requireNonNull(jarDateiname, "Der JAR-Dateiname darf nicht null sein.");
        Objects.requireNonNull(jarVariante, "Die JAR-Variante darf nicht null sein.");
        if (!jarVariante.isEmpty() && !Protokoll.UPDATE_VARIANTEN.contains(jarVariante)) {
            throw new IllegalArgumentException("Unbekannte Bridge-Variante.");
        }
        if (!jarDateiname.isEmpty() && (jarDateiname.contains("/") || jarDateiname.contains("\\")
                || jarDateiname.contains("\n") || jarDateiname.contains("\r")
                || !jarDateiname.toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))) {
            throw new IllegalArgumentException("Der JAR-Dateiname muss eine einzelne JAR-Datei bezeichnen.");
        }
        this.ablage = new UpdateAblage(updateOrdner.toPath(), jarDateiname, jarVariante, aktiveDatei, pluginOrdner);
        this.rueckmeldung = Objects.requireNonNull(rueckmeldung, "Die Rückmeldung darf nicht null sein.");
    }

    private volatile UpdateAblage.Vormerkung vormerkung = new UpdateAblage.Vormerkung("unbekannt", "unbekannt");

    Protokoll.UpdateStand stand(String version, String variante) {
        var stand = vormerkung;
        return new Protokoll.UpdateStand(version, variante, stand.version(), stand.quelle());
    }

    synchronized void pruefeVormerkung() {
        try {
            vormerkung = ablage.vormerkung();
        } catch (IOException | RuntimeException e) {
            vormerkung = new UpdateAblage.Vormerkung("unklar", "unbekannt");
            LOG.warn("Bridge-Vormerkung nicht eindeutig lesbar. Update-Ordner prüfen.", e);
        }
    }

    synchronized void geladen(String version) {
        ablage.geladen(Objects.requireNonNull(version));
    }

    synchronized void mitSitzung(Supplier<Object> sitzung) {
        this.sitzung = Objects.requireNonNull(sitzung);
    }

    private boolean aktuell(Object bindung) {
        return sitzung == null || bindung != null && sitzung.get() == bindung;
    }

    public void empfangeMeta(Protokoll.UpdateMeta meta) {
        empfangeMeta(meta, null, null, rueckmeldung);
    }

    void empfangeMeta(Protokoll.UpdateMeta meta, UpdateTransfer id, Object bindung, Rueckmeldung antwort) {
        var neu = new Auftrag(Objects.requireNonNull(meta), id, bindung, antwort);
        Auftrag alt = null;
        Boolean ergebnis = null;
        synchronized (this) {
            if (!aktuell(bindung)) {
                return;
            }
            try {
                if (id != null && !id.sha256().equalsIgnoreCase(meta.sha256())) {
                    throw new IOException("Hash und Versuch stimmen nicht überein.");
                }
                if (aktiv != null && aktuell(aktiv.auftrag.bindung())) {
                    if (id != null && aktiv.passt(meta.variante(), id, bindung)) {
                        return;
                    }
                    pruefeVorrang(meta.variante(), meta.version(), meta.sha256());
                }
                var stand = pruefeBestand(meta.variante(), meta.version(), meta.sha256());
                if (stand == UpdateAblage.Stand.NEUER) {
                    throw new IOException("Neuere Bridge bereits vorgemerkt.");
                }
                if (stand == UpdateAblage.Stand.IDENTISCH) {
                    alt = verwerfe();
                    ergebnis = true;
                } else {
                    Path teil = ablage.temporaer();
                    try {
                        var transfer = new Transfer(neu, teil, Files.newOutputStream(teil));
                        alt = verwerfe();
                        aktiv = transfer;
                        transfer.waechter = Thread.ofVirtual().name("punish-update-empfang")
                                .start(() -> ueberwache(transfer));
                    } catch (IOException e) {
                        loesche(teil);
                        throw e;
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOG.warn("Bridge-Update {} abgewiesen: {}", meta.version(), e.getMessage());
                ergebnis = false;
            }
        }
        // Rückrufe können beim Plugin-Kanal auf den Serverthread warten.
        if (alt != null) {
            alt.melde(false);
        }
        if (ergebnis != null) {
            neu.melde(ergebnis);
        }
    }

    private void pruefeVorrang(String variante, String version, String hash) throws IOException {
        var bisher = aktiv.auftrag.meta();
        if (!bisher.variante().equals(variante)
                || !UpdateVergleich.neuerVerfuegbar(bisher.version(), version)
                && !(UpdateJarPruefung.gleicheVersion(bisher.version(), version)
                && bisher.sha256().equalsIgnoreCase(hash))) {
            throw new IOException("Laufender Push hat Vorrang oder einen anderen Hash: " + bisher.version());
        }
    }

    public void empfangeBlock(Protokoll.UpdateBlock block) {
        empfangeBlock(block, null, null);
    }

    void empfangeBlock(Protokoll.UpdateBlock block, UpdateTransfer id, Object bindung) {
        Auftrag fehler;
        synchronized (this) {
            if (aktiv == null || !aktiv.passt(block.variante(), id, bindung)) {
                return;
            }
            var meta = aktiv.auftrag.meta();
            try {
                if (!aktuell(bindung) || block.index() != aktiv.erwartet || aktiv.erwartet >= meta.anzahl()
                        || block.daten().length != Math.min(meta.chunkGroesse(), meta.groesse() - aktiv.geschrieben)) {
                    throw new IOException("Sitzung, Blockfolge oder Blocklänge stimmt nicht.");
                }
                aktiv.ausgabe.write(block.daten());
                aktiv.geschrieben += block.daten().length;
                aktiv.erwartet++;
                aktiv.frist = System.nanoTime() + FRIST;
                return;
            } catch (IOException e) {
                LOG.warn("Update {} bei Block {} abgebrochen.", meta.version(), block.index(), e);
                fehler = verwerfeAktivenTransfer();
            }
        }
        fehler.melde(false);
    }

    public void empfangeFertig(Protokoll.UpdateFertig fertig) {
        empfangeFertig(fertig, null, null);
    }

    void empfangeFertig(Protokoll.UpdateFertig fertig, UpdateTransfer id, Object bindung) {
        Transfer transfer;
        boolean erfolg = false;
        synchronized (this) {
            if (aktiv == null || !aktiv.passt(fertig.variante(), id, bindung)) {
                return;
            }
            transfer = abkoppeln();
            var meta = transfer.auftrag.meta();
            try {
                transfer.ausgabe.close();
                if (!aktuell(bindung) || transfer.erwartet != meta.anzahl()
                        || transfer.geschrieben != meta.groesse() || meta.groesse() != fertig.groesse()
                        || !meta.sha256().equalsIgnoreCase(fertig.sha256())
                        || !meta.version().equals(fertig.version())) {
                    throw new IOException("Sitzung gewechselt oder Transfer unvollständig.");
                }
                ablage.uebernehme(transfer.teil, meta.variante(), meta.version(), meta.sha256(), "Proxy");
                pruefeVormerkung();
                erfolg = true;
            } catch (IOException | RuntimeException e) {
                LOG.warn("Bridge-Update {} konnte nicht übernommen werden.", meta.version(), e);
            } finally {
                loesche(transfer.teil);
            }
        }
        transfer.auftrag.melde(erfolg);
    }

    private void ueberwache(Transfer transfer) {
        try {
            while (true) {
                Thread.sleep(1000);
                synchronized (this) {
                    if (aktiv != transfer) {
                        return;
                    }
                }
                pruefeFrist(System.nanoTime());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void pruefeFrist(long jetzt) {
        Auftrag abgelaufen;
        synchronized (this) {
            if (aktiv == null || aktuell(aktiv.auftrag.bindung()) && jetzt - aktiv.frist < 0) {
                return;
            }
            abgelaufen = verwerfeAktivenTransfer();
        }
        LOG.warn("Update {} nach Sitzungsende oder wegen Inaktivität abgebrochen.", abgelaufen.meta().version());
        abgelaufen.melde(false);
    }

    public void abbrechen() {
        Auftrag alt;
        synchronized (this) {
            alt = verwerfe();
        }
        if (alt != null) {
            alt.melde(false);
        }
    }

    private Transfer abkoppeln() {
        Transfer transfer = aktiv;
        aktiv = null;
        if (transfer.waechter != Thread.currentThread()) {
            transfer.waechter.interrupt();
        }
        return transfer;
    }

    private Auftrag verwerfe() {
        return aktiv == null ? null : verwerfeAktivenTransfer();
    }

    private Auftrag verwerfeAktivenTransfer() {
        Transfer transfer = abkoppeln();
        try {
            transfer.ausgabe.close();
        } catch (IOException e) {
            LOG.warn("Update-Teildatei konnte nicht geschlossen werden.", e);
        }
        loesche(transfer.teil);
        return transfer.auftrag;
    }

    private UpdateAblage.Stand pruefeBestand(String variante, String version, String hash) throws IOException {
        var stand = ablage.pruefe(variante, version, hash);
        if (stand != UpdateAblage.Stand.OFFEN) {
            // Die Datei kann seit dem letzten HELLO auch von Hand abgelegt worden sein.
            pruefeVormerkung();
        }
        return stand;
    }

    public synchronized boolean istBereit(String variante, String version, String hash) throws IOException {
        return pruefeBestand(variante, version, hash) == UpdateAblage.Stand.IDENTISCH;
    }

    synchronized boolean downloadNoetig(String variante, String version, String hash) throws IOException {
        return pruefeBestand(variante, version, hash) == UpdateAblage.Stand.OFFEN
                && (aktiv == null || !UpdateVergleich.neuerVerfuegbar(version, aktiv.auftrag.meta().version()));
    }

    public void stelleBereit(String variante, String version, byte[] daten, String hash) throws IOException {
        Objects.requireNonNull(daten, "Die Update-Daten dürfen nicht null sein.");
        if (daten.length == 0 || daten.length > Protokoll.MAX_UPDATE_DATEI_BYTES) {
            throw new IOException("Unzulässige Update-Größe.");
        }
        Auftrag abschluss;
        synchronized (this) {
            if (aktiv != null) {
                pruefeVorrang(variante, version, hash);
            }
            // Ein fehlgeschlagener HTTPS-Import darf weder den Push schließen noch
            // dessen Stream, Blockfolge oder Rückmeldeweg verändern.
            var teil = ablage.temporaer();
            try {
                Files.write(teil, daten);
                ablage.uebernehme(teil, variante, version, hash, "HTTPS");
                pruefeVormerkung();
            } finally {
                loesche(teil);
            }
            abschluss = verwerfe();
        }
        if (abschluss != null) {
            var meta = abschluss.meta();
            abschluss.melde(UpdateJarPruefung.gleicheVersion(meta.version(), version)
                    && meta.sha256().equalsIgnoreCase(hash));
        }
    }

    private void loesche(Path datei) {
        try {
            Files.deleteIfExists(datei);
        } catch (IOException e) {
            LOG.warn("Update-Teildatei konnte nicht gelöscht werden: {}", datei, e);
        }
    }

    static boolean istEmpfangsZulaessig(String variante, String version) {
        String v = variante == null || variante.isBlank()
                ? "bridge" : variante.trim().toLowerCase(java.util.Locale.ROOT);
        String ver = version == null || version.isBlank() ? "unbekannt" : version.trim();
        return VARIANTE_MUSTER.matcher(v).matches() && VERSION_MUSTER.matcher(ver).matches();
    }

    public static String dateinameFuer(String variante, String version) {
        String v = variante == null || variante.isBlank() ? "bridge" : variante.trim().toLowerCase(java.util.Locale.ROOT);
        String ver = version == null || version.isBlank() ? "unbekannt" : version.trim();
        return "PunishSystem-" + ver + "-" + v + ".jar";
    }
}

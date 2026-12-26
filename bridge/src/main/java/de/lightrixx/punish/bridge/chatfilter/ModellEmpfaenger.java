package de.lightrixx.punish.bridge.chatfilter;

import de.lightrixx.punish.net.Protokoll;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class ModellEmpfaenger {

    private static final Logger LOG = LoggerFactory.getLogger(ModellEmpfaenger.class);
    private static final String MODELL = "modell_int8.onnx";
    private static final String VOCAB = "vocab.txt";

    public interface Rueckmeldung {
        void quittung(String dateiname, boolean erfolg);

        void neuLaden();
    }

    private volatile ChatfilterKonfiguration konfiguration;
    private final Rueckmeldung rueckmeldung;
    private Transfer aktiv;
    private Transfer modell;
    private ChatfilterKonfiguration rundenKonfiguration;
    private final java.util.concurrent.Executor pruefDienst;
    private Paar ausstehend;
    private long generation;
    private boolean prueft;

    private record Paar(ChatfilterKonfiguration config, Transfer modell, Transfer vocab, long generation) {
        void aufraeumen() {
            ChatfilterDateisatz.loescheTemporaer(modell.teil);
            ChatfilterDateisatz.loescheTemporaer(vocab.teil);
        }
    }

    private static final class Transfer {
        final Protokoll.ModellMeta meta;
        final Path ziel;
        final Path teil;
        final OutputStream ausgabe;
        final MessageDigest digest;
        long geschrieben;
        int erwartet;

        Transfer(Protokoll.ModellMeta meta, Path ziel, Path teil, OutputStream ausgabe, MessageDigest digest) {
            this.meta = meta;
            this.ziel = ziel;
            this.teil = teil;
            this.ausgabe = ausgabe;
            this.digest = digest;
        }
    }

    public ModellEmpfaenger(ChatfilterKonfiguration konfiguration, Rueckmeldung rueckmeldung) {
        this(konfiguration, rueckmeldung, Runnable::run);
    }

    public ModellEmpfaenger(ChatfilterKonfiguration konfiguration, Rueckmeldung rueckmeldung,
                            java.util.concurrent.Executor pruefDienst) {
        this.pruefDienst = Objects.requireNonNull(pruefDienst);
        this.konfiguration = Objects.requireNonNull(konfiguration, "Die Konfiguration darf nicht null sein.");
        this.rueckmeldung = Objects.requireNonNull(rueckmeldung, "Die Rückmeldung darf nicht null sein.");
    }

    public void setKonfiguration(ChatfilterKonfiguration neu) {
        if (neu != null && !neu.hatLadeFehler()) {
            konfiguration = neu;
        }
    }

    public synchronized void empfangeMeta(Protokoll.ModellMeta meta) {
        Objects.requireNonNull(meta, "Die Meta darf nicht null sein.");
        String name = meta.dateiname();
        if (MODELL.equals(name)) {
            abbrechen();
            rundenKonfiguration = konfiguration;
        } else if (!VOCAB.equals(name) || modell == null || aktiv != null) {
            verwirf(name, "Modell-Transfer unerwartet: " + name);
            return;
        }

        Path teil = null;
        try {
            var cfg = rundenKonfiguration;
            String lokal = MODELL.equals(name) ? cfg.modellDateiname() : cfg.vocabDateiname();
            Path ziel = cfg.dateiAufloesen(lokal).toPath().toAbsolutePath().normalize();
            if (modell != null && ziel.equals(modell.ziel)) {
                throw new IOException("Modell und Vokabular haben dasselbe lokale Ziel: " + ziel);
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            teil = ChatfilterDateisatz.teilDatei(ziel);
            aktiv = new Transfer(meta, ziel, teil, Files.newOutputStream(teil), digest);
            LOG.info("Modell-Transfer gestartet ('{}', {} Bytes in {} Blöcken).",
                    name, meta.groesse(), meta.anzahl());
        } catch (Exception e) {
            if (teil != null) {
                ChatfilterDateisatz.loescheTemporaer(teil);
            }
            LOG.warn("Modell-Transfer '{}' konnte nicht gestartet werden.", name, e);
            abbrechen();
            meldeQuittung(name, false);
        }
    }

    public synchronized void empfangeBlock(Protokoll.ModellBlock block) {
        Objects.requireNonNull(block, "Der Block darf nicht null sein.");
        Transfer laufend = aktiv;
        if (laufend == null || !laufend.meta.dateiname().equals(block.dateiname())) {
            LOG.debug("Modell-Block ohne Transfer verworfen.");
            return;
        }
        byte[] daten = block.daten();
        long laenge = Math.min(laufend.meta.chunkGroesse(), laufend.meta.groesse() - laufend.geschrieben);
        if (block.index() != laufend.erwartet || daten.length != laenge) {
            verwirf(block.dateiname(), "Modell-Block mit unerwartetem Index oder Länge: " + block.dateiname());
            return;
        }
        try {
            laufend.ausgabe.write(daten);
            laufend.digest.update(daten);
            laufend.geschrieben += daten.length;
            laufend.erwartet++;
        } catch (IOException e) {
            LOG.warn("Block für '{}' konnte nicht geschrieben werden.", block.dateiname(), e);
            abbrechen();
            meldeQuittung(block.dateiname(), false);
        }
    }

    public synchronized void empfangeFertig(Protokoll.ModellFertig fertig) {
        Objects.requireNonNull(fertig, "Das Fertig darf nicht null sein.");
        Transfer laufend = aktiv;
        String name = fertig.dateiname();
        if (laufend == null || !laufend.meta.dateiname().equals(name)) {
            LOG.debug("Modell-Fertig ohne Transfer verworfen.");
            return;
        }

        try {
            laufend.ausgabe.close();
            if (laufend.erwartet != laufend.meta.anzahl() || laufend.geschrieben != fertig.groesse()
                    || laufend.geschrieben != laufend.meta.groesse()
                    || !laufend.meta.sha256().equalsIgnoreCase(fertig.sha256())
                    || !HexFormat.of().formatHex(laufend.digest.digest()).equalsIgnoreCase(fertig.sha256())) {
                verwirf(name, "Modell-Datei unvollständig oder Hash fehlerhaft: " + name);
                return;
            }
            if (MODELL.equals(name)) {
                modell = laufend;
                aktiv = null;
                return;
            }
            ausstehend = new Paar(rundenKonfiguration, modell, laufend, generation);
            aktiv = null;
            modell = null;
            rundenKonfiguration = null;
            if (!prueft) {
                prueft = true;
                try {
                    pruefDienst.execute(this::pruefePaare);
                } catch (RuntimeException e) {
                    prueft = false;
                    throw e;
                }
            }
        } catch (Exception e) {
            LOG.warn("Modellpaar konnte nicht übernommen werden.", e);
            abbrechen();
            meldeQuittung(name, false);
        }
    }

    // Höchstens eine native Sitzung zur Probe und ein neueres, wartendes Paar je Bridge.
    private void pruefePaare() {
        while (true) {
            Paar paar;
            synchronized (this) {
                paar = ausstehend;
                if (paar == null) {
                    prueft = false;
                    return;
                }
                ausstehend = null;
            }
            pruefeUndUebernimm(paar);
        }
    }

    private void pruefeUndUebernimm(Paar paar) {
        try {
            var tokenizer = de.lightrixx.punish.chatfilter.BertWordPieceTokenizer.ausZeilen(
                    Files.readAllLines(paar.vocab.teil), 128);
            try (var probe = OnnxToxicityService.laden(paar.modell.teil.toFile(), tokenizer, paar.config.maxZeichen())) {
                probe.bewerte("Test");
            }
            Map<Path, Path> dateien = new LinkedHashMap<>();
            dateien.put(paar.modell.ziel, paar.modell.teil);
            dateien.put(paar.vocab.ziel, paar.vocab.teil);
            synchronized (this) {
                if (generation != paar.generation) { return; }
                ChatfilterDateisatz.uebernehmen(paar.config.datenOrdner().toPath(), dateien);
            }
        } catch (Exception | LinkageError e) {
            LOG.warn("Modellpaar konnte nicht geprüft oder gespeichert werden. Bisherige Dateien bleiben erhalten.", e);
            synchronized (this) {
                if (generation != paar.generation) { return; }
            }
            meldeQuittung(MODELL, false);
            return;
        } finally {
            paar.aufraeumen();
        }
        meldeQuittung(MODELL, true);
        meldeQuittung(VOCAB, true);
        try {
            rueckmeldung.neuLaden();
        } catch (Exception e) {
            LOG.warn("Chatfilter-Reload nach Modell-Sync konnte nicht angefordert werden.", e);
        }
    }

    public synchronized void abbrechen() {
        generation++;
        if (ausstehend != null) {
            ausstehend.aufraeumen();
            ausstehend = null;
        }
        Transfer laufend = aktiv;
        Transfer vorbereitet = modell;
        aktiv = null;
        modell = null;
        rundenKonfiguration = null;
        if (laufend != null) {
            try {
                laufend.ausgabe.close();
            } catch (IOException e) {
                LOG.debug("Part-Datei konnte nicht geschlossen werden.", e);
            }
            ChatfilterDateisatz.loescheTemporaer(laufend.teil);
        }
        if (vorbereitet != null) {
            ChatfilterDateisatz.loescheTemporaer(vorbereitet.teil);
        }
    }

    private void verwirf(String dateiname, String grund) {
        LOG.warn("{}", grund);
        abbrechen();
        meldeQuittung(dateiname, false);
    }

    private void meldeQuittung(String dateiname, boolean erfolg) {
        try {
            rueckmeldung.quittung(dateiname, erfolg);
        } catch (Exception e) {
            LOG.debug("Modell-Quittung fehlgeschlagen.", e);
        }
    }
}

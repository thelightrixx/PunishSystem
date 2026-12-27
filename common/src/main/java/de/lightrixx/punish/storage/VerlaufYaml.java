package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.ServerScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

final class VerlaufYaml {
    private static final Logger LOG = LoggerFactory.getLogger(VerlaufYaml.class);
    private final File historyOrdner;
    private final YamlSpeicher yamlSpeicher;
    private final AtomicLong zaehler;

    VerlaufYaml(File historyOrdner, YamlSpeicher yamlSpeicher, AtomicLong zaehler) {
        this.historyOrdner = historyOrdner;
        this.yamlSpeicher = yamlSpeicher;
        this.zaehler = zaehler;
    }

    Map<UUID, List<HistoryEntry>> archivEintraege() {
        File archivOrdner = new File(historyOrdner, "archive");
        File[] dateien = archivOrdner.listFiles((verzeichnis, name) -> name != null && name.endsWith(".yml"));
        if (dateien == null || dateien.length == 0) {
            return Map.of();
        }
        Map<UUID, List<HistoryEntry>> ergebnis = new LinkedHashMap<>();
        for (File datei : dateien) {
            String name = datei.getName();
            if (name.length() < 36) {
                LOG.warn("History-Archivdatei {} trägt keine gültige UUID und wird übersprungen.", name);
                continue;
            }
            try {
                UUID schluessel = UUID.fromString(name.substring(0, 36));
                List<HistoryEntry> gelesen = ladenDatei(datei, new ArrayList<>());
                if (gelesen == null) {
                    LOG.warn("History-Archivdatei {} ist korrupt und wird übersprungen.", name);
                    continue;
                }
                if (gelesen.isEmpty()) {
                    continue;
                }
                ergebnis.merge(schluessel, gelesen, (links, rechts) -> {
                    List<HistoryEntry> zusammen = new ArrayList<>(links.size() + rechts.size());
                    zusammen.addAll(links);
                    zusammen.addAll(rechts);
                    return zusammen;
                });
            } catch (RuntimeException e) {
                LOG.warn("History-Archivdatei {} konnte für die Migration nicht gelesen werden.", name, e);
            }
        }
        Map<UUID, List<HistoryEntry>> kopie = new LinkedHashMap<>();
        ergebnis.forEach((schluessel, liste) -> kopie.put(schluessel, List.copyOf(liste)));
        return Map.copyOf(kopie);
    }

    boolean archiviere(UUID schluessel, List<HistoryEntry> zuArchivieren) {
        final List<HistoryEntry> snapshot = List.copyOf(zuArchivieren);
        try {
            File archivOrdner = new File(historyOrdner, "archive");
            if (!archivOrdner.exists() && !archivOrdner.mkdirs() && !archivOrdner.exists()) {
                LOG.warn("History-Archivordner {} konnte nicht angelegt werden.", archivOrdner);
                return false;
            }
            String dateiName = schluessel + "-" + System.currentTimeMillis()
                    + "-" + System.nanoTime() + "-" + UUID.randomUUID().toString().substring(0, 8) + ".yml";
            File archivDatei = new File(archivOrdner, dateiName);
            if (SpeicherTransaktion.istAktiv()) {
                SpeicherTransaktion.beiRollback(() -> {
                    try {
                        Files.deleteIfExists(archivDatei.toPath());
                    } catch (IOException e) {
                        throw new IllegalStateException("Unbestätigtes History-Archiv konnte nicht entfernt werden.", e);
                    }
                });
            }
            yamlSpeicher.speichern(konfigurationErstellen(snapshot, List.of()), archivDatei);
            if (!archivDatei.exists()) {
                LOG.warn("History-Archivierung für {} wurde nicht bestätigt (Archivdatei fehlt).", schluessel);
                return false;
            }
            Runnable rotation = () -> {
                // Auch eine bereits bestätigte Aktion darf keine Archive einer
                // gerade laufenden, noch unbestätigten Aktion mitzählen.
                StoreLock.LOCK.writeLock().lock();
                try { rotiereArchiv(archivOrdner); }
                finally { StoreLock.LOCK.writeLock().unlock(); }
            };
            if (!SpeicherTransaktion.verzoegere(rotation)) { rotation.run(); }
            return true;
        } catch (RuntimeException e) {
            LOG.warn("History-Archivierung für {} fehlgeschlagen ({} Einträge).", schluessel, snapshot.size(), e);
            return false;
        }
    }

    private static final Pattern ARCHIVNAME = Pattern.compile(
            "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}-[0-9]+--?[0-9]+-[0-9a-f]{8}\\.yml");

    private static void rotiereArchiv(File archivOrdner) {
        try {
            File[] dateien = archivOrdner.listFiles(datei -> ARCHIVNAME.matcher(datei.getName()).matches()
                    && Files.isRegularFile(datei.toPath(), LinkOption.NOFOLLOW_LINKS));
            if (dateien == null || dateien.length <= 200) {
                return;
            }
            Arrays.sort(dateien,
                    Comparator.comparingLong(File::lastModified));
            int zuLoeschen = dateien.length - 200;
            int geloescht = 0;
            for (int i = 0; i < zuLoeschen; i++) {
                try {
                    if (!dateien[i].delete()) {
                        LOG.warn("Alte History-Archivdatei {} konnte nicht gelöscht werden.",
                                dateien[i].getName());
                        break;
                    }
                    geloescht++;
                } catch (RuntimeException e) {
                    LOG.warn("History-Archiv-Rotation fehlgeschlagen.", e);
                    break;
                }
            }
            LOG.info("History-Archiv rotiert: {} alte Dateien gelöscht.", geloescht);
        } catch (RuntimeException e) {
            LOG.warn("History-Archiv-Rotation fehlgeschlagen.", e);
        }
    }

    void speichern(Map<String, Object> daten, File datei) {
        yamlSpeicher.speichern(daten, datei);
    }

    static void sichereLoeschung(File datei) {
        if (!datei.exists()) {
            return;
        }
        Path quelle = datei.toPath();
        Path backup = quelle.resolveSibling(
                datei.getName() + ".deleted-" + UUID.randomUUID() + ".bak");
        try {
            DateiSicherung.entferneMitSicherung(quelle, backup);
            DateiSicherung.begrenzeLoeschsicherungen(datei);
        } catch (IOException e) {
            throw new IllegalStateException("History-Datei konnte nicht mit Sicherung entfernt werden: " + datei, e);
        }
    }

    List<HistoryEntry> ladenDatei(File datei, List<Object> quarantaene) {
        YamlSpeicher.LadeStatus ladeStatus = YamlSpeicher.status(yamlSpeicher, datei);
        if (ladeStatus.fehler()) {
            return null;
        }
        Map<String, Object> daten = ladeStatus.daten();
        if (daten.containsKey("eintraege") && !(daten.get("eintraege") instanceof List)) {
            LOG.error("Die History-Datei {} hat einen unbrauchbaren 'eintraege'-Abschnitt – "
                    + "halte den bisherigen Bestand (Fail-Closed).", datei.getName());
            return null;
        }
        List<?> rohEintraege = Karten.liste(daten, "eintraege");
        if (rohEintraege == null) {
            rohEintraege = List.of();
        }
        // Auch die Nummern nicht interpretierbarer Einträge bleiben bei einer Reparatur belegt.
        zaehler.accumulateAndGet(Nummernstand.groessteRohnummer(rohEintraege, "id", Long.MAX_VALUE), Math::max);
        List<HistoryEntry> ergebnis = new ArrayList<>();

        for (Object rohObj : rohEintraege) {
            Map<String, Object> roh = Karten.abschnitt(rohObj);
            if (roh == null) {
                LOG.error("Ein History-Eintrag in {} ist korrupt (kein Map) und wird QUARANTIERT (nicht gelöscht).",
                        datei.getName());
                if (rohObj != null) {
                    quarantaene.add(rohObj);
                }
                continue;
            }
            try {
                long id = roh.get("id") instanceof Number zahl ? zahl.longValue() : 0;
                String typName = roh.get("typ") instanceof String wert ? wert : "";
                HistoryType typ;
                try {
                    typ = HistoryType.valueOf(typName);
                } catch (IllegalArgumentException ex) {
                    LOG.error("Unbekannter History-Typ '{}' in {} – Eintrag wird QUARANTIERT (nicht gelöscht, Downgrade-Schutz).",
                            typName, datei.getName());
                    quarantaene.add(rohObj);
                    continue;
                }
                String ausfuehrer = roh.get("ausfuehrer") instanceof String wert ? wert : "Unbekannt";
                String ziel = roh.get("ziel") instanceof String wert ? wert : "";
                String grund = roh.get("grund") instanceof String wert ? wert : "";
                long zeitstempel = roh.get("zeitstempel") instanceof Number zahl ? zahl.longValue() : 0L;
                Long ablauf = roh.get("ablauf") instanceof Number zahl ? zahl.longValue() : null;
                boolean aktiv = alsBoolean(roh.get("aktiv"), true);

                String scope = roh.get("scope") instanceof String wert ? wert : ServerScope.UNBEKANNT_WERT;
                String herkunft = roh.get("herkunft") instanceof String wert ? wert : ServerScope.UNBEKANNT_WERT;
                ergebnis.add(new HistoryEntry(id, typ, ausfuehrer, ziel, grund, zeitstempel, ablauf, aktiv,
                        scope, herkunft));
            } catch (RuntimeException e) {
                LOG.error("Ein History-Eintrag in {} ist korrupt und wird QUARANTIERT (nicht gelöscht). "
                                + "Bitte YAML prüfen/fixen – Eintrag wird bei jedem Save unverändert "
                                + "zurückgeschrieben.",
                        datei.getName(), e);
                quarantaene.add(rohObj);
            }
        }
        return ergebnis;
    }

    static Map<String, Object> konfigurationErstellen(List<HistoryEntry> liste, List<?> rohQuarantaeneListe) {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Object> rohEintraege = new ArrayList<>();
        for (HistoryEntry eintrag : liste) {
            if (eintrag == null) {
                continue;
            }
            Map<String, Object> roh = new LinkedHashMap<>();
            roh.put("id", eintrag.id());
            roh.put("typ", eintrag.typ().name());
            roh.put("ausfuehrer", eintrag.ausfuehrer());
            roh.put("ziel", eintrag.ziel());
            roh.put("grund", eintrag.grund());
            roh.put("zeitstempel", eintrag.zeitstempel());
            if (eintrag.ablauf() != null) roh.put("ablauf", eintrag.ablauf());
            roh.put("aktiv", eintrag.aktiv());
            roh.put("scope", eintrag.scope());
            roh.put("herkunft", eintrag.herkunft());
            rohEintraege.add(roh);
        }
        if (rohQuarantaeneListe != null) {
            for (Object roh : rohQuarantaeneListe) {
                if (roh == null) {
                    continue;
                }
                rohEintraege.add(roh);
            }
        }
        root.put("eintraege", rohEintraege);
        return root;
    }

    private static boolean alsBoolean(Object roh, boolean standard) {
        if (roh instanceof Boolean b) {
            return b;
        }
        if (roh instanceof Number n) {
            return n.intValue() != 0;
        }
        if (roh instanceof String s) {
            String t = s.trim().toLowerCase(Locale.ROOT);
            if (t.equals("true") || t.equals("yes") || t.equals("on") || t.equals("1")) {
                return true;
            }
            if (t.equals("false") || t.equals("no") || t.equals("off") || t.equals("0")) {
                return false;
            }
        }
        return standard;
    }
}

package de.lightrixx.punish.storage;

import de.lightrixx.punish.storage.mysql.MysqlTransaktion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Bestätigt zusammengehörige Änderungen vor ihren sichtbaren Nebenwirkungen. */
public final class SpeicherTransaktion {

    private static final Logger LOG = LoggerFactory.getLogger(SpeicherTransaktion.class);
    private static final ThreadLocal<SpeicherTransaktion> AKTUELL = new ThreadLocal<>();
    private final Map<Object, Ruecknahme> sicherungen = new IdentityHashMap<>();
    private final Map<Object, Map<?, ?>> arbeitskarten = new IdentityHashMap<>();
    private final Map<Object, Runnable> schreibauftraege = new LinkedHashMap<>();
    private final List<Runnable> nachErfolg = new ArrayList<>();
    private final List<Runnable> nachRollback = new ArrayList<>();
    private Throwable teilfehler;
    private boolean schreibt;
    private final MysqlTransaktion mysql = new MysqlTransaktion();

    private YamlJournal journal;

    /** Unter der Dateisperre vor jeder Ersetzung oder Entfernung aufrufen. */
    public static void sichereDatei(Path ziel) throws IOException {
        SpeicherTransaktion tx = AKTUELL.get();
        if (tx != null && tx.journal != null) {
            if (tx.mysql.aktiv()) { throw new IOException("Gemischte SQL- und YAML-Aktion nicht zulässig."); }
            tx.journal.sichern(ziel);
        }
    }

    public static MysqlTransaktion mysql() {
        SpeicherTransaktion tx = AKTUELL.get();
        return tx == null ? null : tx.mysql;
    }

    static boolean istMysqlAktiv() {
        SpeicherTransaktion tx = AKTUELL.get();
        return tx != null && tx.mysql.aktiv();
    }

    private interface Ruecknahme {
        Runnable wiederherstellen();
        default Runnable vorbereiten() { return () -> { }; }
    }

    private SpeicherTransaktion() {
    }

    public static boolean istAktiv() {
        return AKTUELL.get() != null;
    }

    /**
     * Merkt einen synchron gemeldeten Teilfehler für die laufende Transaktion.
     * Außerhalb einer Transaktion bleibt der Aufruf wirkungslos; dort entscheidet
     * der Aufrufer wie bisher selbst über die Behandlung.
     */
    public static void markiereFehler(Throwable fehler) {
        Objects.requireNonNull(fehler, "Der Fehler darf nicht null sein.");
        SpeicherTransaktion tx = AKTUELL.get();
        if (tx != null && tx.teilfehler == null) {
            tx.teilfehler = fehler;
        }
    }

    public static boolean istGesichert(Object teilnehmer) {
        SpeicherTransaktion tx = AKTUELL.get();
        return tx != null && tx.sicherungen.containsKey(teilnehmer);
    }

    /** Ein fehlender Executor erlaubt auch rein speicherinternen Teilnehmern dieselbe Grenze. */
    public static <T> T ausfuehren(IoExecutor io, Supplier<T> arbeit) {
        Objects.requireNonNull(arbeit, "Die Speicheraktion darf nicht null sein.");
        if (istAktiv()) {
            return arbeit.get();
        }
        sperreNachSchreibqueue(io);
        SpeicherTransaktion tx = new SpeicherTransaktion();
        T ergebnis;
        try (tx.mysql) {
            tx.journal = io == null ? null : io.neuesJournal();
            AKTUELL.set(tx);
            try {
                ergebnis = arbeit.get();
                // Ein Dienst darf einen Teilfehler nicht als Erfolg verschlucken. Der
                // Marker wird vor dem Commit geprüft und rollt den Gesamtstand zurück.
                if (tx.teilfehler != null) {
                    throw new IllegalStateException(
                            "Eine Teilaktion ist fehlgeschlagen; der Gesamtstand wurde nicht übernommen.",
                            tx.teilfehler);
                }
                tx.schreibt = true;
                for (Runnable auftrag : List.copyOf(tx.schreibauftraege.values())) {
                    auftrag.run();
                }
                // Archivierung kann die Arbeitskopie erst nach ihrem bestätigten
                // Schreibauftrag kürzen. Auch diese Änderungen müssen sichtbar werden.
                List<Runnable> uebernahmen = tx.sicherungen.values().stream().map(Ruecknahme::vorbereiten).toList();
                if (tx.teilfehler != null) {
                    throw new IllegalStateException("Schreibauftrag unvollständig.", tx.teilfehler);
                }
                if (tx.journal != null && tx.journal.aktiv()) {
                    if (tx.mysql.aktiv()) { throw new IllegalStateException("Gemischte Speicheraktion."); }
                    tx.journal.abschliessen();
                }
                tx.mysql.bestaetigen();
                uebernahmen.forEach(Runnable::run);
            } catch (RuntimeException | Error fehler) {
                // Vor dem ersten Write gibt es nichts zu kompensieren. SQL nimmt
                // alle Änderungen gemeinsam zurück, ohne fremde Zeilen anzufassen.
                boolean kompensieren = tx.schreibt && !tx.mysql.aktiv() && tx.journal == null;
                tx.schreibt = true;
                List<Runnable> kompensationen = new ArrayList<>();
                // Erst alle Speicherstände zurücknehmen, dann die betroffenen
                // Dateien/Zeilen kompensieren. Neuere Aktionen warten an StoreLock.
                for (Ruecknahme sicherung : tx.sicherungen.values()) {
                    Runnable vorher = sicherung.wiederherstellen();
                    if (kompensieren) { kompensationen.add(vorher); }
                }
                for (int i = tx.nachRollback.size() - 1; i >= 0; i--) {
                    kompensationen.add(tx.nachRollback.get(i));
                }
                if (tx.journal != null) { kompensationen.add(tx.journal::zuruecknehmen); }
                for (Runnable kompensation : kompensationen) {
                    try {
                        kompensation.run();
                    } catch (RuntimeException | Error rollbackFehler) {
                        if (fehler != rollbackFehler) {
                            fehler.addSuppressed(rollbackFehler);
                        }
                        if (io != null) {
                            io.markiereUngespeichert(rollbackFehler);
                        }
                        LOG.error("Speicher-Rollback fehlgeschlagen; Bestand muss geprüft werden.", rollbackFehler);
                    }
                }
                throw fehler;
            }
        } finally {
            AKTUELL.remove();
            StoreLock.LOCK.writeLock().unlock();
        }
        for (Runnable auftrag : tx.nachErfolg) {
            try {
                auftrag.run();
            } catch (RuntimeException e) {
                LOG.error("Rückmeldung nach bestätigter Speicherung fehlgeschlagen.", e);
            }
        }
        return ergebnis;
    }

    /** Zwischen Leerlaufprüfung und dem letzten Loader darf kein Login neue Schreibaufträge einreihen. */
    public static AutoCloseable sperreFuerReload(IoExecutor io) {
        sperreNachSchreibqueue(io);
        return StoreLock.LOCK.writeLock()::unlock;
    }

    private static void sperreNachSchreibqueue(IoExecutor io) {
        long frist = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            while (true) {
                long rest = frist - System.nanoTime();
                if (rest <= 0 || (io != null && io.hatAusstehendeAuftraege()
                        && !io.warteAufAbarbeitung(rest, TimeUnit.NANOSECONDS))) {
                    throw new IllegalStateException("Frühere Speicheraufträge wurden nicht rechtzeitig abgeschlossen.");
                }
                rest = frist - System.nanoTime();
                if (rest <= 0 || !StoreLock.LOCK.writeLock().tryLock(rest, TimeUnit.NANOSECONDS)) {
                    throw new IllegalStateException("Der Speicher ist durch eine andere Änderung belegt.");
                }
                if (io == null || !io.hatAusstehendeAuftraege()) {
                    return;
                }
                StoreLock.LOCK.writeLock().unlock();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Das Warten auf den Speicher wurde unterbrochen.", e);
        }
    }

    static boolean uebernehme(IoExecutor io, String schluessel, Runnable auftrag) {
        SpeicherTransaktion tx = AKTUELL.get();
        if (tx == null) {
            return false;
        }
        if (tx.schreibt) {
            io.fuehreBestaetigtAus(auftrag);
        } else {
            Object key = schluessel == null ? new Object() : new SchreibSchluessel(io, schluessel);
            tx.schreibauftraege.remove(key);
            tx.schreibauftraege.put(key, () -> io.fuehreBestaetigtAus(auftrag));
        }
        return true;
    }

    private record SchreibSchluessel(IoExecutor io, String schluessel) {
    }

    /** Liefert true, wenn die Nebenwirkung erst nach dem Commit ausgeführt wird. */
    public static boolean verzoegere(Runnable auftrag) {
        Objects.requireNonNull(auftrag);
        SpeicherTransaktion tx = AKTUELL.get();
        if (tx == null) {
            return false;
        }
        tx.nachErfolg.add(auftrag);
        return true;
    }

    /** Entfernt neu angelegte Nebenbestände, falls die gemeinsame Speicheraktion scheitert. */
    static void beiRollback(Runnable auftrag) {
        SpeicherTransaktion tx = Objects.requireNonNull(AKTUELL.get(), "Keine Speichertransaktion aktiv.");
        tx.nachRollback.add(Objects.requireNonNull(auftrag));
    }

    public static void protokolliereErfolg(Logger logger, String text, Object... argumente) {
        Object[] kopie = argumente.clone();
        Runnable auftrag = () -> logger.info(text, kopie);
        if (!verzoegere(auftrag)) { auftrag.run(); }
    }

    public static <K, V> void sichereKarte(Object teilnehmer, Map<K, V> karte,
                                    BiConsumer<Map<K, V>, Set<K>> persistiereVorher) {
        sichereKarte(teilnehmer, karte, persistiereVorher, null);
    }

    /** Repository-Leser sehen weiter die veröffentlichte Karte, nur der Schreiber seine Arbeitskopie. */
    public static <K, V> void sichereArbeitskarte(Object teilnehmer, Map<K, V> karte,
                                    BiConsumer<Map<K, V>, Set<K>> persistiereVorher,
                                    java.util.function.Consumer<Map<K, V>> publiziere) {
        sichereKarte(teilnehmer, karte, persistiereVorher, Objects.requireNonNull(publiziere));
    }

    @SuppressWarnings("unchecked")
    public static <K, V> Map<K, V> karte(Object teilnehmer, Map<K, V> veroeffentlicht) {
        SpeicherTransaktion tx = AKTUELL.get();
        Map<?, ?> arbeit = tx == null ? null : tx.arbeitskarten.get(teilnehmer);
        return arbeit == null ? veroeffentlicht : (Map<K, V>) arbeit;
    }

    private static <K, V> void sichereKarte(Object teilnehmer, Map<K, V> karte,
                                    BiConsumer<Map<K, V>, Set<K>> persistiereVorher,
                                    java.util.function.Consumer<Map<K, V>> publiziere) {
        SpeicherTransaktion tx = Objects.requireNonNull(AKTUELL.get(), "Keine Speichertransaktion aktiv.");
        if (tx.sicherungen.containsKey(teilnehmer)) {
            return;
        }
        Map<K, V> vorher = new HashMap<>(karte);
        Map<K, V> arbeit = publiziere == null ? karte : kopiereKarte(karte);
        if (publiziere != null) { tx.arbeitskarten.put(teilnehmer, arbeit); }
        tx.sicherungen.put(teilnehmer, new Ruecknahme() {
            @Override public Runnable vorbereiten() {
                if (publiziere == null || arbeit.equals(vorher)) { return () -> { }; }
                // Erst alle Kopien vorbereiten, bevor eine davon veröffentlicht wird.
                Map<K, V> fertig = kopiereKarte(arbeit);
                return () -> publiziere.accept(fertig);
            }
            @Override public Runnable wiederherstellen() {
                Set<K> geaendert = new HashSet<>(vorher.keySet());
                geaendert.addAll(arbeit.keySet());
                geaendert.removeIf(key -> Objects.equals(vorher.get(key), arbeit.get(key)));
                arbeit.clear();
                arbeit.putAll(vorher);
                return () -> {
                    if (!geaendert.isEmpty()) { persistiereVorher.accept(vorher, geaendert); }
                };
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Map<K, V> kopiereKarte(Map<K, V> quelle) {
        if (quelle instanceof java.util.SortedMap<?, ?> sortiert) {
            var kopie = new java.util.concurrent.ConcurrentSkipListMap<K, V>(
                    (java.util.Comparator<? super K>) sortiert.comparator());
            kopie.putAll(quelle);
            return kopie;
        }
        if (quelle instanceof LinkedHashMap<?, ?>) { return new LinkedHashMap<>(quelle); }
        return new java.util.concurrent.ConcurrentHashMap<>(quelle);
    }
}

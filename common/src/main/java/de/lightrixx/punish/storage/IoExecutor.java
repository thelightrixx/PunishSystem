package de.lightrixx.punish.storage;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class IoExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(IoExecutor.class);

    private final ExecutorService executor;
    private final java.util.concurrent.ConcurrentHashMap<String, Runnable> geplanteNeueste =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicBoolean pumpeAktiv = new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicInteger ausstehend = new java.util.concurrent.atomic.AtomicInteger(0);
    private final java.util.concurrent.atomic.AtomicInteger fehlerZaehler = new java.util.concurrent.atomic.AtomicInteger(0);
    private volatile long letzterFehlerZeit = 0L;
    private volatile String letzterFehlerText = "";
    private volatile boolean nichtGespeichert;
    private static final long GESUND_FENSTER_MILLIS = 30L * 60L * 1000L;
    public static final int UEBERLAST_SCHWELLE = 2000;

    private final java.nio.file.Path datenOrdner;

    public IoExecutor() {
        this(null);
    }

    public IoExecutor(java.nio.file.Path datenOrdner) {
        this.datenOrdner = datenOrdner;
        this.executor = Executors.newSingleThreadExecutor(new IoThreadFactory());
    }

    YamlJournal neuesJournal() {
        return datenOrdner == null ? null : new YamlJournal(datenOrdner);
    }

    public int anzahlAusstehend() {
        return ausstehend.get() + geplanteNeueste.size();
    }

    public int anzahlFehler() {
        return fehlerZaehler.get();
    }

    public long letzterFehlerZeit() {
        return letzterFehlerZeit;
    }

    public String letzterFehlerText() {
        return letzterFehlerText;
    }

    public boolean istUeberlastet() {
        return anzahlAusstehend() >= UEBERLAST_SCHWELLE;
    }

    public boolean istGesund() {
        if (nichtGespeichert || istUeberlastet()) {
            return false;
        }
        if (fehlerZaehler.get() == 0) {
            return true;
        }
        return System.currentTimeMillis() - letzterFehlerZeit > GESUND_FENSTER_MILLIS;
    }

    /**
     * Pro Schlüssel, etwa einer Zieldatei, bleibt nur der neueste Schreibauftrag
     * in der Warteschlange. Er ersetzt ältere wartende Aufträge für denselben
     * Schlüssel. So füllen viele Beitritte oder Massenaktionen mit vollständigen
     * Dateischreibvorgängen nicht den Arbeitsspeicher.
     */
    public void ausfuehrenMitSchluessel(String schluessel, Runnable aufgabe) {
        Objects.requireNonNull(schluessel, "Der Schluessel darf nicht null sein.");
        Objects.requireNonNull(aufgabe, "Die I/O-Aufgabe darf nicht null sein.");
        if (SpeicherTransaktion.uebernehme(this, schluessel, aufgabe)) {
            return;
        }
        if (executor.isShutdown()) {
            fuehreAusFallback(aufgabe);
            return;
        }
        Runnable vorherige = geplanteNeueste.put(schluessel, aufgabe);
        int wartend = anzahlAusstehend();
        if (wartend > 1000 && wartend % 500 == 0) {
            LOG.warn("I/O-Queue wächst ({} ausstehend) – Disk langsam oder Massenaktion?", wartend);
        }
        if (vorherige == null && pumpeAktiv.compareAndSet(false, true)) {
            try {
                executor.execute(this::pumpe);
            } catch (RejectedExecutionException e) {
                pumpeAktiv.set(false);
                pumpeSynchron();
            }
        }
    }

    private void pumpe() {
        try {
            while (!geplanteNeueste.isEmpty()) {
                entleereGeplante();
            }
        } finally {
            pumpeAktiv.set(false);
            if (!geplanteNeueste.isEmpty() && pumpeAktiv.compareAndSet(false, true)) {
                try {
                    executor.execute(this::pumpe);
                    return;
                } catch (RejectedExecutionException e) {
                    pumpeAktiv.set(false);
                }
            }
            if (!geplanteNeueste.isEmpty()) {
                pumpeSynchron();
            }
        }
    }

    private void pumpeSynchron() {
        try {
            while (!geplanteNeueste.isEmpty()) {
                entleereGeplante();
            }
        } catch (Throwable t) {
            LOG.error("Beim synchronen Abarbeiten geplanter I/O-Aufgaben ist ein Fehler aufgetreten.", t);
        }
    }

    private void entleereGeplante() {
        for (var eintrag : java.util.List.copyOf(geplanteNeueste.entrySet())) {
            if (geplanteNeueste.remove(eintrag.getKey(), eintrag.getValue())) {
                ausstehend.incrementAndGet();
                try {
                    fuehreMitSqlWiederholungAus(eintrag.getValue());
                } finally {
                    ausstehend.decrementAndGet();
                }
            }
        }
    }

    private void fuehreAusFallback(Runnable aufgabe) {
        fuehreMitSqlWiederholungAus(aufgabe);
    }

    private void fuehreMitSqlWiederholungAus(Runnable aufgabe) {
        while (true) {
            try {
                aufgabe.run();
                return;
            } catch (Throwable t) {
                fehlerZaehler.incrementAndGet();
                letzterFehlerZeit = System.currentTimeMillis();
                letzterFehlerText = String.valueOf(t.getMessage());
                if (!istWiederholbarerSqlFehler(t) || executor.isShutdown()
                        || Thread.currentThread().isInterrupted()) {
                    nichtGespeichert = true;
                    LOG.error("I/O-Auftrag bleibt ungespeichert; Speicherstatus erfordert manuelle Prüfung.", t);
                    return;
                }
                LOG.error("I/O-Auftrag fehlgeschlagen; vorübergehender SQL-Fehler, wiederhole vor Folgeaufträgen.", t);
                try {
                    TimeUnit.SECONDS.sleep(1L);
                } catch (InterruptedException e) {
                    nichtGespeichert = true;
                    Thread.currentThread().interrupt();
                    LOG.error("Wiederholung eines SQL-Auftrags unterbrochen; Auftrag bleibt ungespeichert.", e);
                    return;
                }
            }
        }
    }

    private static boolean istWiederholbarerSqlFehler(Throwable fehler) {
        for (Throwable ursache = fehler; ursache != null; ursache = ursache.getCause()) {
            if (ursache instanceof SQLException sql) {
                String sqlState = sql.getSQLState();
                if (sql instanceof SQLTransientException || sql instanceof SQLRecoverableException
                        || (sqlState != null && (sqlState.startsWith("08") || sqlState.startsWith("40")))) {
                    return true;
                }
            }
        }
        return false;
    }

    void fuehreBestaetigtAus(Runnable auftrag) {
        for (int versuch = 1; ; versuch++) {
            try {
                auftrag.run();
                return;
            } catch (RuntimeException | Error fehler) {
                fehlerZaehler.incrementAndGet();
                letzterFehlerZeit = System.currentTimeMillis();
                letzterFehlerText = String.valueOf(fehler.getMessage());
                if (versuch >= 3 || SpeicherTransaktion.mysql() != null && SpeicherTransaktion.mysql().aktiv()
                        || !istWiederholbarerSqlFehler(fehler)
                        || executor.isShutdown() || Thread.currentThread().isInterrupted()) {
                    throw fehler;
                }
                LOG.warn("Vorübergehender SQL-Fehler bei bestätigter Änderung; Wiederholung {} von 2.", versuch);
                try {
                    TimeUnit.SECONDS.sleep(1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Bestätigter Schreibauftrag wurde unterbrochen.", e);
                }
            }
        }
    }

    public void ausfuehren(Runnable aufgabe) {
        Objects.requireNonNull(aufgabe, "Die I/O-Aufgabe darf nicht null sein.");
        if (SpeicherTransaktion.uebernehme(this, null, aufgabe)) {
            return;
        }
        if (executor.isShutdown()) {
            fuehreAusFallback(aufgabe);
            return;
        }
        try {
            int wartend = ausstehend.incrementAndGet();
            if (wartend > 1000 && wartend % 500 == 0) {
                LOG.warn("I/O-Queue wächst ({} ausstehend) – Disk langsam oder Massenaktion?", wartend);
            }
            executor.execute(() -> {
                try {
                    fuehreMitSqlWiederholungAus(aufgabe);
                } finally {
                    ausstehend.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            ausstehend.decrementAndGet();
            LOG.warn("I/O-Aufgabe nach Shutdown – führe synchron aus statt zu verwerfen.", e);
            fuehreAusFallback(aufgabe);
        }
    }

    public boolean warteAufIdle(long wartezeit, TimeUnit einheit) {
        if (SpeicherTransaktion.istAktiv()) {
            return true; // Der äußere Commit bestätigt die aufgezeichneten Aufträge.
        }
        return warteAufAbarbeitung(wartezeit, einheit) && !nichtGespeichert && geplanteNeueste.isEmpty();
    }

    void markiereUngespeichert(Throwable fehler) {
        nichtGespeichert = true;
        fehlerZaehler.incrementAndGet();
        letzterFehlerZeit = System.currentTimeMillis();
        letzterFehlerText = String.valueOf(fehler.getMessage());
    }

    boolean hatAusstehendeAuftraege() {
        return pumpeAktiv.get() || anzahlAusstehend() != 0;
    }

    boolean warteAufAbarbeitung(long wartezeit, TimeUnit einheit) {
        Objects.requireNonNull(einheit, "Die Zeiteinheit darf nicht null sein.");
        if (executor.isShutdown()) {
            return !hatAusstehendeAuftraege();
        }

        if (Thread.currentThread().getName().startsWith("PunishSystem-IO-")) {
            return true;
        }
        java.util.concurrent.Future<?> barriere;
        try {
            barriere = executor.submit(() -> {
            });
        } catch (RejectedExecutionException e) {
            return !hatAusstehendeAuftraege();
        }
        try {
            barriere.get(wartezeit, einheit);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean herunterfahren(long wartezeit, TimeUnit einheit) {
        Objects.requireNonNull(einheit, "Die Zeiteinheit darf nicht null sein.");
        executor.shutdown();
        try {
            if (!executor.awaitTermination(wartezeit, einheit)) {
                LOG.warn("Der I/O-Executor wurde nicht innerhalb der Wartezeit fertig ({} ausstehend); "
                                + "erzwinge Abbruch mit kurzer Grace statt doppelter Voll-Wartezeit.",
                        ausstehend.get());
                java.util.List<Runnable> rest = executor.shutdownNow();
                if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                    LOG.error("Der I/O-Executor konnte auch nach erzwungenem Abbruch nicht beendet werden.");
                    return false;
                }
                for (Runnable aufgabe : rest) {
                    try {
                        aufgabe.run();
                    } catch (Throwable t) {
                        LOG.error("Beim Nachholen einer queued I/O-Aufgabe ist ein Fehler aufgetreten.", t);
                    }
                }

                return !nichtGespeichert;
            }
            return !nichtGespeichert;
        } catch (InterruptedException e) {
            LOG.warn("Das Warten auf das Beenden des I/O-Executors wurde unterbrochen.");
            executor.shutdownNow();
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static final class IoThreadFactory implements ThreadFactory {
        private final AtomicInteger zaehler = new AtomicInteger(1);

        @Override
        public Thread newThread(@NotNull Runnable aufgabe) {
            Thread thread = new Thread(aufgabe, "PunishSystem-IO-" + zaehler.getAndIncrement());
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((t, e) ->
                    LOG.error("Unbehandelter Fehler im IO-Thread {}", t.getName(), e));
            return thread;
        }
    }
}

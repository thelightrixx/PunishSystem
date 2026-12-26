package de.lightrixx.punish.service;

import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.HistoryRepository;
import de.lightrixx.punish.storage.SpeicherTransaktion;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class HistoryService {

    private final HistoryRepository historyRepository;
    public void beobachterHinzufuegen(java.util.function.BiConsumer<UUID, HistoryEntry> beobachter) {
        historyRepository.beobachterHinzufuegen(beobachter);
    }

    public void aktionsSammlerHinzufuegen(java.util.function.BiConsumer<UUID, HistoryEntry> sammler) {
        historyRepository.aktionsSammlerHinzufuegen(sammler);
    }

    public void ereignisBeobachterHinzufuegen(java.util.function.Consumer<de.lightrixx.punish.model.HistoryEreignis> beobachter) {
        historyRepository.ereignisBeobachterHinzufuegen(beobachter);
    }

    public HistoryService(HistoryRepository historyRepository) {
        this.historyRepository = Objects.requireNonNull(historyRepository,
                "Das HistoryRepository darf nicht null sein.");
    }

    public de.lightrixx.punish.storage.IoExecutor ioExecutor() {
        return historyRepository.ioExecutor();
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, UUID zielUuid,
                            String zielName, String grund, Long ablauf) {
        hinzufuegen(typ, ausfuehrer, zielUuid, zielName, grund, ablauf, false);
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, UUID zielUuid,
                            String zielName, String grund, Long ablauf,
                            ServerScope scope, String herkunft) {
        hinzufuegen(typ, ausfuehrer, zielUuid, zielName, grund, ablauf, scope, herkunft, false);
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, UUID zielUuid,
                            String zielName, String grund, Long ablauf,
                            ServerScope scope, String herkunft, boolean silent) {
        try {
            Objects.requireNonNull(typ, "Der History-Typ darf nicht null sein.");
            Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
            Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
            Objects.requireNonNull(zielName, "Der Zielname darf nicht null sein.");

            historyRepository.hinzufuegenNeu(typ, ausfuehrer, zielUuid, zielName, grund, ablauf,
                    scopeFuer(typ, scope),
                    herkunft, silent);
        } catch (RuntimeException e) {
            SpeicherTransaktion.markiereFehler(e);
            throw e;
        }
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, UUID zielUuid,
                            String zielName, String grund, Long ablauf, boolean silent) {
        hinzufuegen(typ, ausfuehrer, zielUuid, zielName, grund, ablauf,
                ServerScope.unbekannt(), ServerScope.UNBEKANNT_WERT, silent);
    }

    public void hinzufuegenDauerhaft(HistoryType typ, String ausfuehrer, UUID zielUuid,
                                     String zielName, String grund, Long ablauf,
                                     ServerScope scope, String herkunft) {
        hinzufuegenDauerhaft(typ, ausfuehrer, zielUuid, zielName, grund, ablauf, scope, herkunft, false);
    }

    public void hinzufuegenDauerhaft(HistoryType typ, String ausfuehrer, UUID zielUuid,
                                     String zielName, String grund, Long ablauf,
                                     ServerScope scope, String herkunft, boolean silent) {
        hinzufuegen(typ, ausfuehrer, zielUuid, zielName, grund, ablauf, scope, herkunft, silent);
        try {
            if (!historyRepository.warteAufPersistenz(5, TimeUnit.SECONDS)) {
                IllegalStateException fehler = new IllegalStateException(
                        "History konnte nicht rechtzeitig dauerhaft gespeichert werden.");
                SpeicherTransaktion.markiereFehler(fehler);
                throw fehler;
            }
        } catch (RuntimeException e) {
            SpeicherTransaktion.markiereFehler(e);
            throw e;
        }
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, String ziel,
                            String grund, Long ablauf) {
        hinzufuegen(typ, ausfuehrer, ziel, grund, ablauf, false);
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, String ziel,
                            String grund, Long ablauf, ServerScope scope, String herkunft) {
        hinzufuegen(typ, ausfuehrer, ziel, grund, ablauf, scope, herkunft, false);
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, String ziel,
                            String grund, Long ablauf, ServerScope scope, String herkunft, boolean silent) {
        try {
            Objects.requireNonNull(typ, "Der History-Typ darf nicht null sein.");
            Objects.requireNonNull(ausfuehrer, "Der Ausführende darf nicht null sein.");
            Objects.requireNonNull(ziel, "Das Ziel darf nicht null sein.");

            historyRepository.hinzufuegenNeu(typ, ausfuehrer, ziel, grund, ablauf,
                    scopeFuer(typ, scope),
                    herkunft, silent);
        } catch (RuntimeException e) {
            SpeicherTransaktion.markiereFehler(e);
            throw e;
        }
    }

    public void hinzufuegen(HistoryType typ, String ausfuehrer, String ziel,
                            String grund, Long ablauf, boolean silent) {
        hinzufuegen(typ, ausfuehrer, ziel, grund, ablauf,
                ServerScope.unbekannt(), ServerScope.UNBEKANNT_WERT, silent);
    }

    public List<HistoryEntry> findeSpielerHistory(UUID zielUuid, int limit) {
        Objects.requireNonNull(zielUuid, "Die Ziel-UUID darf nicht null sein.");
        return historyRepository.finden(zielUuid, limit);
    }

    private static String scopeFuer(HistoryType typ, ServerScope scope) {
        if (scope != null && scope.typ() != ServerScope.Typ.UNBEKANNT) {
            return scope.speicherwert();
        }
        return switch (typ) {
            case AUTO_BANN, AUTO_PARDON, AUTO_BANN_EXPIRED -> ServerScope.GLOBAL_WERT;
            case WARN_ADD, WARN_EDIT, WARN_REMOVE, REPORT_ADD, REPORT_CLOSE,
                    VERSTOSS_ADD, VERSTOSS_EDIT, VERSTOSS_REMOVE, RESET -> HistoryEntry.OHNE_GELTUNGSBEREICH;
            default -> ServerScope.UNBEKANNT_WERT;
        };
    }

    public java.util.Optional<UUID> schluesselFuer(HistoryEntry eintrag) {
        return historyRepository.schluesselFuer(eintrag);
    }

    public List<HistoryEntry> findeServerHistory(int limit) {
        return historyRepository.findeAlle(limit);
    }

    public HistoryRepository.Seite findeServerHistorySeite(int seite, int groesse, int limit) {
        return historyRepository.findeSeite(seite, groesse, limit);
    }

    public int anzahlSpielerHistory(UUID zielUuid) {
        return historyRepository.anzahlFuer(zielUuid);
    }

    public void fuerJedenSeit(long seit, java.util.function.Consumer<HistoryEntry> auswertung) {
        historyRepository.fuerJedenSeit(seit, auswertung);
    }

    /**
     * Gesamter Verlauf ohne Limit (bereits im Speicher geladen). Für Auswertungen
     * wie die Team-Statistik, die nicht auf die neuesten Einträge beschränkt sein dürfen.
     */
    public List<HistoryEntry> findeAlle() {
        return historyRepository.alleSchluessel().values().stream()
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .toList();
    }
}

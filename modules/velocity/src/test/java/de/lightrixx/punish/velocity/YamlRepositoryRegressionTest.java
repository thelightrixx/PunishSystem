package de.lightrixx.punish.velocity;

import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.FreezeRecord;
import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.IpMuteRecord;
import de.lightrixx.punish.model.IpTimeoutRecord;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.model.NoteRecord;
import de.lightrixx.punish.model.ReportRecord;
import de.lightrixx.punish.model.TimeoutRecord;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.FreezeRepository;
import de.lightrixx.punish.storage.HistoryRepository;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.IpBanRepository;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.IpTimeoutRepository;
import de.lightrixx.punish.storage.MuteRepository;
import de.lightrixx.punish.storage.NoteRepository;
import de.lightrixx.punish.storage.ReportRepository;
import de.lightrixx.punish.storage.SpeicherTransaktion;
import de.lightrixx.punish.storage.TimeoutRepository;
import de.lightrixx.punish.storage.VerstossRepository;
import de.lightrixx.punish.storage.WarnRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.nio.file.Files;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class YamlRepositoryRegressionTest {

    private static final String IP = "192.0.2.10";
    private static final ServerScope GLOBAL = ServerScope.global();

    @TempDir
    File ordner;

    private final UUID spieler = UUID.randomUUID();
    private final SnakeYamlSpeicher yaml = new SnakeYamlSpeicher();
    private final IoExecutor io = new IoExecutor();

    @ParameterizedTest
    @ValueSource(strings = {"warns", "verstoesse", "notizen", "history"})
    void quarantinierteEintraegeBehaltenIhreNummer(String art) throws Exception {
        var datei = Files.createDirectories(ordner.toPath().resolve(art)).resolve(spieler + ".yml");
        boolean history = art.equals("history");
        String feld = history ? "eintraege" : art;
        String id = history ? "id" : "nummer";
        Files.writeString(datei, feld + ": [{" + id + ": 1, typ: NEU, erstellt-am: 0}]");
        var repo = shard(art, spieler);
        repo.laden().run();
        repo.hinzufuegen().accept("Neu");
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        var liste = (List<?>) yaml.laden(datei.toFile()).get(feld);
        assertEquals(List.of(1L, 2L), liste.stream()
                .map(e -> ((Number) ((Map<?, ?>) e).get(id)).longValue()).sorted().toList());
    }

    @org.junit.jupiter.api.Test
    void archivrotationVerschontFremdeDateien() throws Exception {
        var archiv = Files.createDirectories(ordner.toPath().resolve("history/archive"));
        var fremd = Files.writeString(archiv.resolve("fremd.yml"), "eigen: true");
        Files.setLastModifiedTime(fremd, java.nio.file.attribute.FileTime.fromMillis(1));
        for (int i = 0; i < 200; i++) {
            Files.writeString(archiv.resolve(spieler + "-1234567890123-" + i + "-abcdef12.yml"), "{}");
        }
        var repo = new HistoryRepository(ordner, yaml, io);
        StringBuilder daten = new StringBuilder("eintraege:\n");
        for (int i = 1; i <= 1000; i++) {
            daten.append("  - {id: ").append(i).append(", typ: BAN, ziel: Alex, zeitstempel: 1}\n");
        }
        Files.writeString(archiv.getParent().resolve(spieler + ".yml"), daten);
        repo.laden();
        repo.hinzufuegenNeu(HistoryType.BAN, "Mod", spieler, "Alex", "Grund", null);
        assertTrue(io.warteAufIdle(5, TimeUnit.SECONDS));
        assertEquals("eigen: true", Files.readString(fremd));
        try (var dateien = Files.list(archiv)) {
            assertEquals(200L, dateien.filter(p -> p.getFileName().toString().startsWith(spieler.toString()))
                    .filter(p -> p.getFileName().toString().endsWith(".yml")).count());
        }
        assertEquals(1000, repo.finden(spieler, 1100).size());
    }

    @AfterEach
    void stoppeIo() {
        io.herunterfahren(5, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bans", "mutes", "timeouts", "freezes", "ipbans", "ipmutes", "iptimeouts", "reports"})
    void verdraengterEintragBleibtNachEntfernenUndNeustartInaktiv(String art) {
        File datei = new File(ordner, art + ".yml");
        Map<String, Object> alt = strafEintrag("verdrängt");
        Map<String, Object> neu = strafEintrag("Gewinner");
        Map<String, Object> daten = new LinkedHashMap<>();
        if ("reports".equals(art)) {
            alt = Map.of("id", 1, "erstellt-am", 1L, "ziel-uuid", spieler.toString(), "grund", "verdrängt", "original", "erhalten");
            neu = Map.of("id", 1, "erstellt-am", 1L, "ziel-uuid", spieler.toString(), "grund", "Gewinner");
            daten.put("reports", List.of(neu, alt));
        } else if (art.startsWith("ip")) {
            String listenname = switch (art) {
                case "ipbans" -> "ip-banns";
                case "ipmutes" -> "ip-mutes";
                case "iptimeouts" -> "ip-timeouts";
                default -> throw new AssertionError(art);
            };
            daten.put(listenname, List.of(alt, neu));
        } else {
            daten.put(spieler.toString(), alt);
            daten.put(spieler + "|global", neu);
        }
        yaml.speichern(daten, datei);
        Map<String, Object> roh = yaml.laden(datei);
        Object original = art.startsWith("ip") ? ((List<?>) roh.values().iterator().next()).getFirst()
                : "reports".equals(art) ? ((List<?>) roh.get("reports")).getLast() : roh.get(spieler.toString());

        var repository = straftyp(art);
        repository.laden().run();
        assertEquals(1, repository.alle().get().size());
        assertEquals("Gewinner", repository.entfernen().get().orElseThrow());

        var neuGestartet = straftyp(art);
        neuGestartet.laden().run();
        assertTrue(neuGestartet.alle().get().isEmpty(), "Der verdrängte Altbestand darf nicht wieder aktiv werden.");
        Map<String, Object> gespeichert = yaml.laden(datei);
        if (art.startsWith("ip") || "reports".equals(art)) {
            assertEquals(List.of(original), gespeichert.get("quarantaene"));
        } else {
            assertEquals(original, gespeichert.get("quarantaene|" + spieler));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"warns", "notizen", "verstoesse", "history"})
    void kaltstartLaedtGesundeShardsUndSchuetztBeschaedigteDatei(String art) throws Exception {
        UUID defekt = UUID.randomUUID();
        var gesund = shard(art, spieler);
        var kaputt = shard(art, defekt);
        gesund.hinzufuegen().accept("gesunder Bestand");
        kaputt.hinzufuegen().accept("alter Bestand");
        var verzeichnis = ordner.toPath().resolve(art);
        var fremd = Files.writeString(verzeichnis.resolve("fremd.yml"), "gehört: jemand-anderem\n");
        var kaputteDatei = Files.writeString(verzeichnis.resolve(defekt + ".yml"), "kaputt: [\n");

        kaputt.laden().run();
        assertEquals(List.of("alter Bestand"), kaputt.texte().get());

        var kalt = shard(art, spieler);
        kalt.laden().run();
        assertEquals(List.of("gesunder Bestand"), kalt.texte().get());
        var defektKalt = shard(art, defekt);
        defektKalt.laden().run();
        assertThrows(IllegalStateException.class, () -> defektKalt.hinzufuegen().accept("würde überschreiben"));
        assertTrue(defektKalt.texte().get().isEmpty());
        assertEquals("kaputt: [\n", Files.readString(kaputteDatei));

        kalt.hinzufuegen().accept("weiterhin schreibbar");
        assertEquals(2, kalt.texte().get().size());
        assertEquals("gehört: jemand-anderem\n", Files.readString(fremd));
        Files.writeString(kaputteDatei, "{}\n");
        defektKalt.laden().run();
        defektKalt.hinzufuegen().accept("nach Reparatur");
        assertEquals(List.of("nach Reparatur"), defektKalt.texte().get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"warns", "notizen", "verstoesse", "history"})
    void letzterDateiauftragBestimmtDenKaltstart(String art) {
        var repository = shard(art, spieler);
        repository.hinzufuegen().accept("vorher");
        SpeicherTransaktion.ausfuehren(io, () -> {
            repository.entfernen().run();
            repository.hinzufuegen().accept("vorläufig");
            repository.entfernen().run();
            repository.hinzufuegen().accept("Endstand");
            return null;
        });
        var kalt = shard(art, spieler);
        kalt.laden().run();
        assertEquals(List.of("Endstand"), kalt.texte().get());
        SpeicherTransaktion.ausfuehren(io, () -> {
            kalt.entfernen().run();
            kalt.hinzufuegen().accept("vorläufig");
            kalt.entfernen().run();
            return null;
        });
        assertFalse(new File(new File(ordner, art), spieler + ".yml").exists());
    }

    private Map<String, Object> strafEintrag(String grund) {
        return Map.of("spieler-name", "Steve", "ip", IP, "grund", grund,
                "ausfuehrer", "Team", "erstellt-am", 1L, "ablauf-am", Long.MAX_VALUE,
                "scope", "global", "original", "erhalten");
    }

    private record Strafen(Runnable laden, Supplier<? extends Collection<?>> alle,
                           Supplier<Optional<String>> entfernen) {
    }

    private Strafen straftyp(String art) {
        return switch (art) {
            case "bans" -> {
                var repo = new BanRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.entbannen(spieler, GLOBAL).map(BanRecord::grund));
            }
            case "mutes" -> {
                var repo = new MuteRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.entmuten(spieler, GLOBAL).map(MuteRecord::grund));
            }
            case "timeouts" -> {
                var repo = new TimeoutRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.timeoutAufheben(spieler, GLOBAL).map(TimeoutRecord::grund));
            }
            case "freezes" -> {
                var repo = new FreezeRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.entfreezen(spieler, GLOBAL).map(FreezeRecord::grund));
            }
            case "ipbans" -> {
                var repo = new IpBanRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.entbannen(IP, GLOBAL).map(IpBanRecord::grund));
            }
            case "ipmutes" -> {
                var repo = new IpMuteRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.entmuten(IP, GLOBAL).map(IpMuteRecord::grund));
            }
            case "iptimeouts" -> {
                var repo = new IpTimeoutRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.timeoutAufheben(IP, GLOBAL).map(IpTimeoutRecord::grund));
            }
            case "reports" -> {
                var repo = new ReportRepository(ordner, yaml, io);
                yield new Strafen(repo::laden, repo::alle, () -> repo.entfernen(1L).map(ReportRecord::grund));
            }
            default -> throw new AssertionError(art);
        };
    }

    private record Shard(Runnable laden, Consumer<String> hinzufuegen, Runnable entfernen,
                         Supplier<List<String>> texte) {
    }

    private Shard shard(String art, UUID uuid) {
        return switch (art) {
            case "warns" -> {
                var repo = new WarnRepository(ordner, yaml, io);
                yield new Shard(repo::laden, text -> repo.hinzufuegen(uuid, "Steve", text, "Team"),
                        () -> assertTrue(repo.entfernen(uuid, repo.finden(uuid).getFirst().nummer()).isPresent()),
                        () -> repo.finden(uuid).stream().map(WarnRecord::grund).toList());
            }
            case "notizen" -> {
                var repo = new NoteRepository(ordner, yaml, io);
                yield new Shard(repo::laden, text -> repo.hinzufuegen(uuid, "Steve", text, "Team"),
                        () -> assertTrue(repo.entfernen(uuid, repo.finden(uuid).getFirst().nummer()).isPresent()),
                        () -> repo.finden(uuid).stream().map(NoteRecord::text).toList());
            }
            case "verstoesse" -> {
                var repo = new VerstossRepository(ordner, yaml, io);
                yield new Shard(repo::laden, text -> repo.hinzufuegen(uuid, "Steve", text, "Team"),
                        () -> assertTrue(repo.entfernen(uuid, repo.finden(uuid).getFirst().nummer()).isPresent()),
                        () -> repo.finden(uuid).stream().map(VerstossRecord::grund).toList());
            }
            case "history" -> {
                var repo = new HistoryRepository(ordner, yaml, io);
                yield new Shard(repo::laden, text -> repo.hinzufuegenNeu(HistoryType.BAN_IP, "Team", uuid, IP, text, null),
                        () -> assertEquals(1, repo.loescheIpEintraege(IP)),
                        () -> repo.finden(uuid, 10).stream().map(HistoryEntry::grund).toList());
            }
            default -> throw new AssertionError(art);
        };
    }
}

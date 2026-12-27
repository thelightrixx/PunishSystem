package de.lightrixx.punish.velocity;

import de.lightrixx.punish.core.OfflineVerzeichnis;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.FreezeRecord;
import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.HistoryType;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.IpMuteRecord;
import de.lightrixx.punish.model.IpTimeoutRecord;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.TimeoutRecord;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.FreezeRepository;
import de.lightrixx.punish.storage.HistoryRepository;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.IpBanRepository;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.IpTimeoutRepository;
import de.lightrixx.punish.storage.MuteRepository;
import de.lightrixx.punish.storage.NoteRepository;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.storage.ReportRepository;
import de.lightrixx.punish.storage.TimeoutRepository;
import de.lightrixx.punish.storage.VerpassteBroadcastsRepository;
import de.lightrixx.punish.storage.VerstossRepository;
import de.lightrixx.punish.storage.WarnRepository;
import de.lightrixx.punish.storage.mysql.MysqlKonfiguration;
import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import de.lightrixx.punish.storage.mysql.YamlNachMysqlMigrator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tiefen-Audit (M6/M11): echte YAML-Dateien → {@link YamlNachMysqlMigrator} → echte Datenbank → Rückvergleich.
 * Läuft nur mit konfigurierter Verbindung, sonst sauber übersprungen.
 */
class MysqlMigrationEchtTest {

    private static final String TRICKY = "Ümlaut, Emoji \uD83D\uDE00, \"Anführung\", #hash, | pipe, \\slash, \nZeile";

    @TempDir
    Path temp;

    private IoExecutor io;
    private SnakeYamlSpeicher yaml;
    private File daten;
    private File plugin;
    private MysqlVerbindung mysql;

    private static final OfflineVerzeichnis VERZEICHNIS = new OfflineVerzeichnis() {
        @Override
        public Optional<ExternSpieler> findeNachName(String name) {
            return Optional.empty();
        }

        @Override
        public Optional<ExternSpieler> findeNachUuid(UUID uuid) {
            return Optional.empty();
        }

        @Override
        public boolean istMainThread() {
            return false;
        }
    };

    @BeforeEach
    void vorbereiten() throws Exception {
        String db = wert("punish.it.db", null);
        String user = wert("punish.it.user", null);
        Assumptions.assumeTrue(db != null && user != null,
                "Keine Test-Datenbank konfiguriert – Migrationstest übersprungen.");
        io = new IoExecutor();
        yaml = new SnakeYamlSpeicher();
        daten = temp.resolve("daten").toFile();
        plugin = temp.resolve("plugin").toFile();
        assertTrue(daten.mkdirs() || daten.isDirectory());
        assertTrue(plugin.mkdirs() || plugin.isDirectory());
        mysql = MysqlVerbindung.oeffnen(new MysqlKonfiguration(
                wert("punish.it.host", "127.0.0.1"), zahl("punish.it.port", 3306), db, user,
                wert("punish.it.password", ""), false, 5));
        MysqlSchema.initialisieren(mysql);
        leeren();
        try (Connection verbindung = mysql.verbindung(); Statement sql = verbindung.createStatement()) {
            sql.executeUpdate("DELETE FROM " + MysqlSchema.T_META
                    + " WHERE schluessel IN ('yaml_migration','report_zaehler') OR schluessel LIKE 'nr.%'");
        }
    }

    @AfterEach
    void aufraeumen() {
        if (io != null) {
            io.herunterfahren(10, TimeUnit.SECONDS);
        }
        if (mysql != null) {
            mysql.schliessen();
        }
    }

    @Test
    @DisplayName("YAML-Bestand wird vollständig, feldgenau und idempotent nach MySQL migriert")
    void migrationUebertraegtAlleStrafarten() {
        long ablauf = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(1);
        UUID global = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID server = UUID.fromString("22222222-2222-4222-8222-222222222222");

        BanRepository yamlBans = new BanRepository(daten, yaml, io);
        yamlBans.laden();
        assertTrue(yamlBans.bannenWennFrei(new BanRecord(global, "Globaler", TRICKY, "Mod Ü",
                1_700_000_000_000L, null, false, ServerScope.global())));
        assertTrue(yamlBans.bannenWennFrei(new BanRecord(server, "Server-Spieler", "Grund", "Konsole",
                1_700_000_000_001L, ablauf, true, ServerScope.server("lobby"))));

        MuteRepository yamlMutes = new MuteRepository(daten, yaml, io);
        yamlMutes.laden();
        assertTrue(yamlMutes.mutenWennFrei(new MuteRecord(server, "Spieler", TRICKY, "Mod",
                1_700_000_000_000L, ablauf, ServerScope.server("skyblock"))));

        TimeoutRepository yamlTimeouts = new TimeoutRepository(daten, yaml, io);
        yamlTimeouts.laden();
        assertTrue(yamlTimeouts.timeoutVerhaengenWennFrei(new TimeoutRecord(global, "Spieler", TRICKY,
                "Mod", 1_700_000_000_000L, ablauf, ServerScope.global())));

        FreezeRepository yamlFreezes = new FreezeRepository(daten, yaml, io);
        yamlFreezes.laden();
        assertTrue(yamlFreezes.freezenWennFrei(new FreezeRecord(global, "Spieler", TRICKY, "Mod",
                1_700_000_000_000L, Long.MAX_VALUE, ServerScope.unbekannt())));

        IpBanRepository yamlIpBans = new IpBanRepository(daten, yaml, io);
        yamlIpBans.laden();
        assertTrue(yamlIpBans.bannenWennFrei(new IpBanRecord("::1", TRICKY, "Mod",
                1_700_000_000_000L, null, ServerScope.global())));

        IpMuteRepository yamlIpMutes = new IpMuteRepository(daten, yaml, io);
        yamlIpMutes.laden();
        assertTrue(yamlIpMutes.mutenWennFrei(new IpMuteRecord("10.0.0.9", TRICKY, "Mod",
                1_700_000_000_000L, ablauf, ServerScope.server("lobby"))));

        IpTimeoutRepository yamlIpTimeouts = new IpTimeoutRepository(daten, yaml, io);
        yamlIpTimeouts.laden();
        assertTrue(yamlIpTimeouts.timeoutVerhaengenWennFrei(new IpTimeoutRecord("192.168.1.1", TRICKY,
                "Mod", 1_700_000_000_000L, ablauf, ServerScope.global())));

        WarnRepository yamlWarns = new WarnRepository(daten, yaml, io);
        yamlWarns.laden();
        var warnMitSchwelle = yamlWarns.hinzufuegen(global, "Spieler", TRICKY, "Mod");
        assertTrue(yamlWarns.vormerken(global, warnMitSchwelle,
                new de.lightrixx.punish.model.WarnRecord.Vormerkung(1, VerstossStufe.LOW, true, TRICKY)));
        yamlWarns.hinzufuegen(global, "Spieler", "zweiter", "Mod2");

        NoteRepository yamlNotizen = new NoteRepository(daten, yaml, io);
        yamlNotizen.laden();
        yamlNotizen.hinzufuegen(global, "Spieler", TRICKY, "Mod");

        VerstossRepository yamlVerstoesse = new VerstossRepository(daten, yaml, io);
        yamlVerstoesse.laden();
        yamlVerstoesse.hinzufuegen(global, "Spieler", TRICKY, "Mod", VerstossStufe.HIGH);

        HistoryRepository yamlHistory = new HistoryRepository(daten, yaml, io);
        yamlHistory.laden();
        for (int i = 0; i < 30; i++) {
            yamlHistory.hinzufuegenNeu(HistoryType.MUTE, "Mod" + i, global, "Spieler", "Mute " + i,
                    null, "global", "lobby");
        }
        yamlHistory.hinzufuegenNeu(HistoryType.PARDON, "Admin", global, "Spieler", "Grund",
                null, "global", "lobby");

        assertTrue(io.warteAufIdle(30, TimeUnit.SECONDS), "YAML-Schreibqueue muss leer laufen");

        Map<UUID, List<HistoryEntry>> historyVorher = yamlHistory.alleSchluessel();
        List<BanRecord> bansVorher = List.copyOf(yamlBans.alle());
        List<MuteRecord> mutesVorher = List.copyOf(yamlMutes.alle());
        List<TimeoutRecord> timeoutsVorher = List.copyOf(yamlTimeouts.alle());
        List<FreezeRecord> freezesVorher = List.copyOf(yamlFreezes.alle());
        List<IpBanRecord> ipBansVorher = List.copyOf(yamlIpBans.alle());
        List<IpMuteRecord> ipMutesVorher = List.copyOf(yamlIpMutes.alle());
        List<IpTimeoutRecord> ipTimeoutsVorher = List.copyOf(yamlIpTimeouts.alle());

        int migriert = YamlNachMysqlMigrator.migrieren(daten, plugin, yaml, io, VERZEICHNIS, mysql, 90);
        int erwartet = bansVorher.size() + mutesVorher.size() + timeoutsVorher.size()
                + freezesVorher.size() + ipBansVorher.size() + ipMutesVorher.size()
                + ipTimeoutsVorher.size() + 2 + 1 + 1 + 31;
        assertEquals(erwartet, migriert, "Jeder YAML-Eintrag muss genau einmal übernommen werden");

        BanRepository mysqlBans = new BanRepository(mysql, io);
        mysqlBans.laden();
        assertEquals(bansVorher.size(), List.copyOf(mysqlBans.alle()).size());
        assertTrue(List.copyOf(mysqlBans.alle()).containsAll(bansVorher),
                "Banns müssen den Migrationspfad feldgenau überstehen");

        MuteRepository mysqlMutes = new MuteRepository(mysql, io);
        mysqlMutes.laden();
        assertEquals(mutesVorher, List.copyOf(mysqlMutes.alle()));

        TimeoutRepository mysqlTimeouts = new TimeoutRepository(mysql, io);
        mysqlTimeouts.laden();
        assertEquals(timeoutsVorher, List.copyOf(mysqlTimeouts.alle()));

        FreezeRepository mysqlFreezes = new FreezeRepository(mysql, io);
        mysqlFreezes.laden();
        assertEquals(freezesVorher, List.copyOf(mysqlFreezes.alle()));

        IpBanRepository mysqlIpBans = new IpBanRepository(mysql, io);
        mysqlIpBans.laden();
        assertEquals(ipBansVorher, List.copyOf(mysqlIpBans.alle()));

        IpMuteRepository mysqlIpMutes = new IpMuteRepository(mysql, io);
        mysqlIpMutes.laden();
        assertEquals(ipMutesVorher, List.copyOf(mysqlIpMutes.alle()));

        IpTimeoutRepository mysqlIpTimeouts = new IpTimeoutRepository(mysql, io);
        mysqlIpTimeouts.laden();
        assertEquals(ipTimeoutsVorher, List.copyOf(mysqlIpTimeouts.alle()));

        WarnRepository mysqlWarns = new WarnRepository(mysql, io);
        mysqlWarns.laden();
        assertEquals(yamlWarns.finden(global), mysqlWarns.finden(global));

        NoteRepository mysqlNotizen = new NoteRepository(mysql, io);
        mysqlNotizen.laden();
        assertEquals(yamlNotizen.finden(global), mysqlNotizen.finden(global));

        VerstossRepository mysqlVerstoesse = new VerstossRepository(mysql, io);
        mysqlVerstoesse.laden();
        assertEquals(yamlVerstoesse.finden(global), mysqlVerstoesse.finden(global));

        HistoryRepository mysqlHistory = new HistoryRepository(mysql, io);
        mysqlHistory.laden();
        assertEquals(historyVorher, mysqlHistory.alleSchluessel(),
                "History muss mit IDs, Zeitstempeln und aktiv-Status identisch sein");


        int zweiterLauf = YamlNachMysqlMigrator.migrieren(daten, plugin, yaml, io, VERZEICHNIS, mysql, 90);
        assertEquals(migriert, zweiterLauf, "Wiederholte Migration darf nichts verdoppeln");
        HistoryRepository nachZweitem = new HistoryRepository(mysql, io);
        nachZweitem.laden();
        assertEquals(historyVorher, nachZweitem.alleSchluessel(),
                "Idempotenz: zweiter Lauf darf keine Duplikate erzeugen");
    }

    @Test
    @DisplayName("YAML-History-Archiv (history/archive) wird nach T_HISTORY_ARCHIV migriert")
    void archivWirdMigriert() throws Exception {
        UUID spieler = UUID.fromString("33333333-3333-4333-8333-333333333333");
        HistoryRepository yamlHistory = new HistoryRepository(daten, yaml, io);
        yamlHistory.laden();
        yamlHistory.hinzufuegenNeu(HistoryType.MUTE, "Mod", spieler, "Spieler", "aktiv",
                null, "global", "lobby");
        assertTrue(io.warteAufIdle(30, TimeUnit.SECONDS));

        File archivOrdner = new File(new File(daten, "history"), "archive");
        assertTrue(archivOrdner.mkdirs() || archivOrdner.isDirectory());
        Map<String, Object> archivEintrag = new java.util.LinkedHashMap<>();
        archivEintrag.put("id", 9001L);
        archivEintrag.put("typ", HistoryType.MUTE.name());
        archivEintrag.put("ausfuehrer", "Archiv-Mod");
        archivEintrag.put("ziel", "Spieler");
        archivEintrag.put("grund", "archivierter Eintrag");
        archivEintrag.put("zeitstempel", 1_700_000_000_000L);
        archivEintrag.put("aktiv", true);
        archivEintrag.put("scope", "global");
        archivEintrag.put("herkunft", "lobby");
        Map<String, Object> archivRoot = new java.util.LinkedHashMap<>();
        archivRoot.put("eintraege", List.of(archivEintrag));
        File archivDatei = new File(archivOrdner, spieler + "-archiv-test.yml");
        yaml.speichern(archivRoot, archivDatei);
        assertTrue(archivDatei.isFile(), "Archiv-Fixture muss geschrieben sein");

        int migriert = YamlNachMysqlMigrator.migrieren(daten, plugin, yaml, io, VERZEICHNIS, mysql, 90);
        assertEquals(2, migriert,
                "Ein Live-Eintrag und ein Archiveintrag müssen migriert werden, war: " + migriert);
        assertEquals(1L, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_HISTORY_ARCHIV
                        + " WHERE id = 9001 AND schluessel = '" + spieler + "'"),
                "Archiv-Eintrag muss in T_HISTORY_ARCHIV liegen");
    }

    private BanRecord beispielBann() {
        return new BanRecord(UUID.randomUUID(), "Ziel", "Grund", "Mod",
                1_700_000_000_000L, null, false, ServerScope.global());
    }

    private int migrieren() {
        return YamlNachMysqlMigrator.migrieren(daten, plugin, yaml, io, VERZEICHNIS, mysql, 90);
    }

    @Test
    void migrationOhneHauptdateiDarfVorhandeneSicherungNichtUebergehen() throws Exception {
        var sicherung = daten.toPath().resolve("bans.yml.bak.2");
        java.nio.file.Files.writeString(sicherung, "{}");
        assertThrows(IllegalStateException.class, this::migrieren);
        assertFalse(java.nio.file.Files.exists(daten.toPath().resolve("bans.yml")));
        assertEquals("{}", java.nio.file.Files.readString(sicherung));
        java.nio.file.Files.writeString(daten.toPath().resolve("bans.yml"), "{}");
        assertEquals(0, migrieren());
    }

    @Test
    void beschaedigteCachezeitWirdBeiMigrationNichtZumHeutigenKontakt() throws Exception {
        var datei = plugin.toPath().resolve("player_cache.yml");
        java.nio.file.Files.writeString(datei, UUID.randomUUID()
                + ": {name: Alex, letzte-ip: 192.0.2.4, zuletzt-gesehen: kaputt}");
        assertThrows(IllegalStateException.class, this::migrieren);
        assertEquals(0, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_SPIELER));
    }

    @Test
    void defekteQuelleDarfBestaetigteZeilenNichtEntfernen() throws Exception {
        assertTrue(new BanRepository(mysql, io).bannenWennFrei(beispielBann()));
        assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
        var quelle = daten.toPath().resolve("bans.yml");
        for (String defekt : List.of("bann: [", "   ", "fehlerhaft: kaputt", "{}")) {
            java.nio.file.Files.writeString(quelle, defekt);
            assertThrows(IllegalStateException.class, this::migrieren, defekt);
            assertEquals(1, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS));
            assertEquals(defekt, java.nio.file.Files.readString(quelle));
        }
    }

    @Test
    void fehlerInLetzterQuelleVerhindertTeilimport() throws Exception {
        assertTrue(new BanRepository(daten, yaml, io).bannenWennFrei(beispielBann()));
        assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
        var quelle = daten.toPath().resolve("missed_broadcasts.yml");
        java.nio.file.Files.writeString(quelle, "cursor: falsch");
        assertThrows(IllegalStateException.class, this::migrieren);
        assertEquals(0, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS));
        java.nio.file.Files.writeString(quelle, "cursor: {}");
        assertEquals(1, migrieren());
    }

    @Test
    void alteBannRevisionEntferntKeinenFremdenErsatz() {
        var a = new BanRepository(mysql, io);
        var b = new BanRepository(mysql, io);
        var alt = beispielBann();
        assertTrue(a.bannenWennFrei(alt));
        b.laden();
        var neu = new BanRecord(alt.spielerUuid(), "Ziel", "Ersatz", "Team", alt.erstelltAm() + 1,
                null, false, alt.scope());
        assertTrue(a.ersetzenWenn(alt.spielerUuid(), alt.scope(), alt::equals, neu).isPresent());
        assertThrows(IllegalStateException.class, () ->
                b.entbannenWenn(alt.spielerUuid(), alt.scope(), alt::equals));
        b.laden();
        assertEquals(neu, b.finden(alt.spielerUuid(), alt.scope()).orElseThrow());
    }

    @Test
    void bestehendeWarnTabelleWirdOhneDatenverlustErweitert() throws Exception {
        var id = UUID.randomUUID();
        var vorher = new WarnRepository(mysql, io).hinzufuegen(id, "Probe", "Grund", "Mod");
        try (Connection verbindung = mysql.verbindung(); Statement sql = verbindung.createStatement()) {
            sql.execute("ALTER TABLE " + MysqlSchema.T_WARNS + " DROP COLUMN eskalation");
        }
        MysqlSchema.initialisieren(mysql);
        MysqlSchema.initialisieren(mysql);
        var repo = new WarnRepository(mysql, io);
        repo.laden();
        assertEquals(vorher, repo.finden(id).getFirst());
    }

    @Test
    void abbruchVorSchreibenEntferntKeineFremdeZeile() {
        var a = new BanRepository(mysql, io);
        var b = new BanRepository(mysql, io);
        var bann = beispielBann();
        a.laden();
        b.laden();
        assertTrue(a.bannenWennFrei(bann));
        assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
        assertThrows(IllegalStateException.class, () -> b.dauerhaft(() -> {
            assertTrue(b.bannenWennFrei(bann));
            throw new IllegalStateException("Abbruch vor dem ersten Schreiben");
        }));
        assertEquals(1, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS));
    }

    @Test
    void zweiteVerbindungSiehtKeinenOffenenTeilstand() {
        var sql = new BanRepository(mysql, io);
        var sichtbar = new java.util.concurrent.atomic.AtomicLong(-1);
        assertThrows(IllegalStateException.class, () -> sql.dauerhaft(() -> {
            assertTrue(sql.bannenWennFrei(beispielBann()));
            io.ausfuehren(() -> {
                sichtbar.set(java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS)).join());
                throw new IllegalStateException("Fehler nach dem ersten Schreibauftrag");
            });
            return null;
        }));
        assertEquals(0, sichtbar.get());
        assertEquals(0, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS));
    }

    private void start(boolean aktiviert) {
        MysqlStartMigration.ausfuehren(aktiviert, daten, plugin, yaml, io, VERZEICHNIS, mysql, 90);
    }

    @Test
    void offenerImportSperrtStartUndSchliesstErstNachBeidenModerationsbereichenAb() throws Exception {
        var faelle = new File(daten, "faelle.yml");
        yaml.speichern(Map.of("zaehler", 17L, "eintraege", List.of(Map.of("id", 12L, "name", "Fall"))), faelle);
        assertTrue(new BanRepository(daten, yaml, io).bannenWennFrei(beispielBann()));
        assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
        var pruefung = daten.toPath().resolve("chatfilter-pruefung.yml");
        java.nio.file.Files.writeString(pruefung, "eintraege: unbrauchbar");
        start(false);
        assertTrue(MysqlSchema.istLeer(mysql));
        assertThrows(IllegalStateException.class, () -> start(true));
        assertTrue(MysqlSchema.migrationOffen(mysql));
        assertTrue(MysqlSchema.istLeer(mysql));
        assertThrows(IllegalStateException.class, () -> start(false));
        java.nio.file.Files.writeString(pruefung, "zaehler: 2\neintraege: [{id: 2, wert: Test}]");
        start(true);
        assertTrue(!MysqlSchema.migrationOffen(mysql));
        assertEquals(1, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS));
        assertEquals(4, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_MODERATION));
        var speicher = new ModerationsSpeicher(daten, yaml, io, mysql, "faelle");
        speicher.laden();
        assertEquals(18, speicher.naechsteId());
        assertEquals("Fall", speicher.alle().getFirst().get("name"));
        // Nach bewusster Leerung darf eine alte Quelle auch beim zweiten Start nichts reaktivieren.
        leeren();
        start(true);
        start(true);
        assertTrue(MysqlSchema.istLeer(mysql));
    }

    @Test
    void gleichVieleAberAndereZeilenUndFehlenderCursorWerdenNichtUeberschrieben() throws Exception {
        var bann = beispielBann();
        assertTrue(new BanRepository(daten, yaml, io).bannenWennFrei(bann));
        var cursor = new File(daten, "missed_broadcasts.yml");
        yaml.speichern(Map.of("cursor", Map.of(bann.spielerUuid().toString(), 77L)), cursor);
        assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
        assertEquals(1, migrieren());
        assertEquals(1, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_MISSED_CURSOR));
        java.nio.file.Files.delete(cursor.toPath());
        assertThrows(IllegalStateException.class, this::migrieren);
        yaml.speichern(Map.of("cursor", Map.of(bann.spielerUuid().toString(), 77L)), cursor);
        try (Connection verbindung = mysql.verbindung(); Statement sql = verbindung.createStatement()) {
            sql.executeUpdate("UPDATE " + MysqlSchema.T_BANS + " SET grund = 'Fremder Stand'");
        }
        assertThrows(IllegalStateException.class, this::migrieren);
        assertEquals(1, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS + " WHERE grund = 'Fremder Stand'"));
    }

    @Test
    void spaeterSqlFehlerLaesstNurDenOffenenMarkerZurueck() throws Exception {
        assertTrue(new BanRepository(daten, yaml, io).bannenWennFrei(beispielBann()));
        assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
        try (Connection verbindung = mysql.verbindung(); Statement sql = verbindung.createStatement()) {
            sql.execute("CREATE TRIGGER it_migration_abbruch BEFORE UPDATE ON " + MysqlSchema.T_META
                    + " FOR EACH ROW BEGIN IF NEW.schluessel='yaml_migration' AND NEW.wert='fertig' THEN "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Simulierter Abbruch'; END IF; END");
            try {
                assertThrows(IllegalStateException.class, () -> start(true));
                assertTrue(MysqlSchema.istLeer(mysql));
                assertTrue(MysqlSchema.migrationOffen(mysql));
            } finally {
                sql.execute("DROP TRIGGER it_migration_abbruch");
            }
        }
        start(true);
        assertEquals(1, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS));
    }

    @Test
    void alterNamensstandDarfNeuerenWederImBetriebNochNachNeustartErsetzen() {
        var aktuell = new CachedPlayer(UUID.randomUUID(), "Alex", "192.0.2.1", System.currentTimeMillis());
        var alt = new CachedPlayer(UUID.randomUUID(), "Alex", "192.0.2.2", aktuell.zuletztGesehen() - 10_000);
        for (boolean sql : List.of(false, true)) {
            var cache = sql ? new PlayerCache(mysql, io, VERZEICHNIS) : new PlayerCache(plugin, yaml, io, VERZEICHNIS);
            cache.aktualisieren(aktuell);
            cache.aktualisieren(alt);
            assertEquals(aktuell, cache.findenNachName("Alex").orElseThrow());
            cache.aktualisieren(new CachedPlayer(aktuell.uuid(), "Vorher", "unbekannt", alt.zuletztGesehen()));
            assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
            cache.laden();
            assertEquals(aktuell, cache.findenNachName("Alex").orElseThrow());
            cache.aktualisieren(alt.mitZuletztGesehen(aktuell.zuletztGesehen()));
            assertTrue(cache.findenNachName("Alex").isEmpty());
            assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
            cache.laden();
            assertTrue(cache.findenNachName("Alex").isEmpty());
        }
    }

    @Test
    void ipv6AltformWirdGeloeschtUndFehlgeschlageneFristbereinigungNachgeholt() throws Exception {
        var cache = new PlayerCache(mysql, io, VERZEICHNIS);
        long jetzt = System.currentTimeMillis();
        UUID uuid = UUID.randomUUID();
        try (Connection verbindung = mysql.verbindung(); Statement sql = verbindung.createStatement()) {
            sql.executeUpdate("INSERT INTO " + MysqlSchema.T_IP_HISTORIE + " VALUES "
                    + "('2001:0db8:0:0:0:0:0:1','" + uuid + "','Alt'," + jetzt + "),"
                    + "('192.0.2.2','" + uuid + "','Alt'," + (jetzt - 5000) + ")");
            cache.laden();
            cache.anonymisiereIpUndHistorie("2001:db8::1");
            cache.laden();
            assertTrue(cache.findeNachIpMitHistorie("2001:db8::1").isEmpty());
            assertEquals(1, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_IP_HISTORIE));
            sql.execute("CREATE TRIGGER it_retention BEFORE DELETE ON " + MysqlSchema.T_IP_HISTORIE
                    + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Simulierter Löschfehler'");
            try {
                assertThrows(IllegalStateException.class, () -> cache.sweepAbgelaufeneIps(jetzt, 1000));
            } finally {
                sql.execute("DROP TRIGGER it_retention");
            }
            cache.sweepAbgelaufeneIps(jetzt, 1000);
            assertEquals(0, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_IP_HISTORIE));
        }
    }

    @Test
    void jederTabellenfehlerNimmtDenGesamtenImportZurueck() throws Exception {
        UUID id = UUID.randomUUID();
        long jetzt = System.currentTimeMillis();
        new BanRepository(daten, yaml, io).bannenWennFrei(beispielBann());
        new MuteRepository(daten, yaml, io).mutenWennFrei(new MuteRecord(id, "Alex", "Test", "Mod",
                jetzt, jetzt + 60000, ServerScope.global()));
        new TimeoutRepository(daten, yaml, io).timeoutVerhaengenWennFrei(new TimeoutRecord(id, "Alex", "Test",
                "Mod", jetzt, jetzt + 60000, ServerScope.global()));
        new FreezeRepository(daten, yaml, io).freezenWennFrei(new FreezeRecord(id, "Alex", "Test",
                "Mod", jetzt, jetzt + 60000, ServerScope.global()));
        new IpBanRepository(daten, yaml, io).bannenWennFrei(new IpBanRecord("192.0.2.1", "Test", "Mod",
                jetzt, null, ServerScope.global()));
        new IpMuteRepository(daten, yaml, io).mutenWennFrei(new IpMuteRecord("192.0.2.1", "Test",
                "Mod", jetzt, jetzt + 60000, ServerScope.global()));
        new IpTimeoutRepository(daten, yaml, io).timeoutVerhaengenWennFrei(new IpTimeoutRecord("192.0.2.1",
                "Test", "Mod", jetzt, jetzt + 60000, ServerScope.global()));
        new WarnRepository(daten, yaml, io).hinzufuegen(id, "Alex", "Test", "Team");
        new NoteRepository(daten, yaml, io).hinzufuegen(id, "Alex", "Test", "Team");
        new VerstossRepository(daten, yaml, io).hinzufuegen(id, "Alex", "Test", "Team", VerstossStufe.HIGH);
        new ReportRepository(daten, yaml, io).hinzufuegen(id, "Alex", UUID.randomUUID(), "Steve", "Test", "lobby");
        new HistoryRepository(daten, yaml, io).hinzufuegenNeu(HistoryType.MUTE, "Mod", id, "Alex", "Test",
                null, "global", "lobby");
        yaml.speichern(Map.of("eintraege", List.of(Map.of("id", 100, "typ", "MUTE", "ausfuehrer", "Mod",
                "ziel", "Alex", "grund", "Test", "zeitstempel", jetzt, "aktiv", true, "scope", "global",
                "herkunft", "lobby"))), new File(daten, "history/archive/" + id + "-alt.yml"));
        new PlayerCache(plugin, yaml, io, VERZEICHNIS).aktualisieren(new CachedPlayer(id, "Alex", "192.0.2.1", jetzt));
        var nachrichten = new VerpassteBroadcastsRepository(daten, yaml, io);
        nachrichten.ablegen("test", "Text");
        nachrichten.cursorSetzen(id, jetzt);
        assertTrue(io.warteAufIdle(10, TimeUnit.SECONDS));
        try (Connection verbindung = mysql.verbindung(); Statement sql = verbindung.createStatement()) {
            for (String tabelle : MysqlSchema.ALLE_TABELLEN) {
                sql.execute("CREATE TRIGGER it_import AFTER INSERT ON " + tabelle
                        + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Abbruch " + tabelle + "'");
                try {
                    var fehler = assertThrows(IllegalStateException.class, () -> start(true), tabelle);
                    Throwable grund = fehler;
                    while (grund.getCause() != null) { grund = grund.getCause(); }
                    assertTrue(grund.getMessage().contains("Abbruch " + tabelle), grund.toString());
                    assertTrue(MysqlSchema.istLeer(mysql), tabelle);
                    assertTrue(MysqlSchema.migrationOffen(mysql), tabelle);
                } finally {
                    sql.execute("DROP TRIGGER it_import");
                }
            }
        }
        start(true);
        start(true);
        for (String tabelle : MysqlSchema.ALLE_TABELLEN) {
            assertEquals(tabelle.equals(MysqlSchema.T_MODERATION) ? 2 : 1,
                    zaehle("SELECT COUNT(*) FROM " + tabelle), tabelle);
        }
    }

    @Test
    void zweiSqlSichtenVergebenKeineGleicheHistoriennummer() {
        var erste = new HistoryRepository(mysql, io);
        var zweite = new HistoryRepository(mysql, io);
        erste.laden();
        zweite.laden();
        erste.hinzufuegenNeu(HistoryType.MUTE, "Team", UUID.randomUUID(), "Alex", "Erste", null);
        zweite.hinzufuegenNeu(HistoryType.MUTE, "Team", UUID.randomUUID(), "Steve", "Zweite", null);
        erste.laden();
        assertEquals(2, erste.findeAlle(20).stream().map(HistoryEntry::id).distinct().count());
    }

    @Test
    void nummernUeberlebenLeereListenUndKaltstart() {
        UUID id = UUID.randomUUID();
        for (boolean sql : List.of(false, true)) {
            var verlauf = sql ? new HistoryRepository(mysql, io) : new HistoryRepository(daten, yaml, io);
            var warns = sql ? new WarnRepository(mysql, io) : new WarnRepository(daten, yaml, io);
            verlauf.hinzufuegenNeu(HistoryType.BAN_IP, "Team", "192.0.2.1", "Test", null);
            long alt = verlauf.findeAlle(1).getFirst().id();
            assertEquals(1, verlauf.loescheIpEintraege("192.0.2.1"));
            int nummer = warns.hinzufuegen(id, "Alex", "Test", "Team").nummer();
            assertTrue(warns.entfernen(id, nummer).isPresent());
            var neu = sql ? new HistoryRepository(mysql, io) : new HistoryRepository(daten, yaml, io);
            var neueWarns = sql ? new WarnRepository(mysql, io) : new WarnRepository(daten, yaml, io);
            neu.laden();
            neueWarns.laden();
            neu.hinzufuegenNeu(HistoryType.BAN_IP, "Team", "192.0.2.1", "Test", null);
            assertTrue(neu.findeAlle(1).getFirst().id() > alt);
            assertTrue(neueWarns.hinzufuegen(id, "Alex", "Neu", "Team").nummer() > nummer);
        }
    }

    @Test
    void alteScopeUndIpSchluesselWerdenGezieltEntferntUndKollisionenBleibenErhalten() throws Exception {
        var bans = new BanRepository(mysql, io);
        var ips = new IpBanRepository(mysql, io);
        var id = UUID.randomUUID();
        var scope = ServerScope.server("lobby");
        assertTrue(bans.bannenWennFrei(new BanRecord(id, "Alex", "Test", "Team", 1000, null, false, scope)));
        assertTrue(ips.bannenWennFrei(new IpBanRecord("2001:db8::1", "Test", "Team", 1000, null, scope)));
        try (Connection verbindung = mysql.verbindung(); Statement sql = verbindung.createStatement()) {
            sql.executeUpdate("UPDATE " + MysqlSchema.T_BANS + " SET scope='server:lobby'");
            sql.executeUpdate("UPDATE " + MysqlSchema.T_IP_BANS
                    + " SET ip='2001:0db8:0:0:0:0:0:1', scope='server:lobby'");
            bans.laden();
            ips.laden();
            assertTrue(bans.entbannen(id, scope).isPresent());
            assertTrue(ips.entbannen("2001:db8::1", scope).isPresent());
            assertEquals(0, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_BANS));
            assertEquals(0, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_IP_BANS));
            sql.executeUpdate("INSERT INTO " + MysqlSchema.T_IP_BANS + " (ip,scope,grund,ausfuehrer,erstellt_am)"
                    + " VALUES ('192.0.2.1','lobby','A','Mod',1000),('192.0.2.1','server:lobby','B','Mod',2000)");
            assertThrows(IllegalStateException.class, ips::laden);
            assertEquals(2, zaehle("SELECT COUNT(*) FROM " + MysqlSchema.T_IP_BANS));
        }
    }

    @Test
    void kaputterExpliziterScopeGiltNichtGlobal() {
        var id = UUID.randomUUID();
        yaml.speichern(Map.of(id + "|server:", Map.of("spieler-name", "Alex", "grund", "Test",
                "erstellt-am", 1000, "ausfuehrer", "Team")), new File(daten, "bans.yml"));
        var bans = new BanRepository(daten, yaml, io);
        bans.laden();
        assertTrue(bans.alle().isEmpty());
        assertThrows(IllegalStateException.class, this::migrieren);
    }

    private long zaehle(String sql) {
        try (Connection verbindung = mysql.verbindung();
             Statement statement = verbindung.createStatement();
             java.sql.ResultSet ergebnis = statement.executeQuery(sql)) {
            return ergebnis.next() ? ergebnis.getLong(1) : -1L;
        } catch (Exception e) {
            throw new IllegalStateException("Zählabfrage fehlgeschlagen: " + sql, e);
        }
    }

    private void leeren() {
        try (Connection c = mysql.verbindung(); Statement s = c.createStatement()) {
            for (String tabelle : MysqlSchema.ALLE_TABELLEN) {
                s.execute("DELETE FROM " + tabelle);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Testdaten konnten nicht geleert werden.", e);
        }
    }

    private static String wert(String schluessel, String standard) {
        String wert = System.getProperty(schluessel);
        if (wert == null) {
            wert = System.getenv(schluessel.replace('.', '_').toUpperCase(java.util.Locale.ROOT));
        }
        return wert == null || wert.isBlank() ? standard : wert;
    }

    private static int zahl(String schluessel, int standard) {
        String wert = wert(schluessel, null);
        return wert == null ? standard : Integer.parseInt(wert);
    }
}

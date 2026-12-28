package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TabVorschlagIpTest {

    @Test
    void leereSpielerauswahlWirftNicht() {
        var spieler = mock(org.bukkit.entity.Player.class);
        when(spieler.getName()).thenReturn("Tester");
        when(spieler.hasPermission(anyString())).thenReturn(true);
        try (var bukkit = org.mockito.Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getOnlinePlayers).thenReturn(List.of(spieler));
            assertEquals(List.of(), weiterleitung("ban", "punish.ban")
                    .vorschlaege(spieler, new String[]{""}));
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ban", "mute", "timeout", "mute-ip", "timeout-ip",
            "mute-all", "timeout-all"})
    void zeitbegrenzteStrafenBietenAuchMitPermRechtKeineDauerPermAn(String name) {
        var config = mock(BridgeKonfiguration.class);
        when(config.dauerListe(anyString())).thenReturn(List.of("10m", "perm", "perma", "permanent"));
        var sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenReturn(true);
        var befehl = new BridgeBefehlWeiterleitung(mock(KanalClient.class), name, "pruefrecht", true, config);
        String[] args = name.endsWith("-all") ? new String[]{""} : new String[]{"Ziel", ""};
        assertEquals(List.of("10m"), befehl.vorschlaege(sender, args));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"mute", "timeout", "mute-ip", "timeout-ip"})
    void editZeitbegrenzterStrafenBietetKeineDauerPermAn(String typ) {
        var config = mock(BridgeKonfiguration.class);
        when(config.dauerListe(anyString())).thenReturn(List.of("10m", "perm", "perma", "permanent"));
        var sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenReturn(true);
        var befehl = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "punish-edit", "punish.edit", true, config);
        assertEquals(List.of("dauer=10m"), befehl.vorschlaege(sender, new String[]{typ, "Ziel", "dauer="}));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"status", "history"})
    void abfrageTabBeachtetEinzelneServerRechteUndDenFreezeFilter(String typ) {
        var befehl = weiterleitung("punish-" + typ, "punish." + typ);
        var serverSender = sender("punish." + typ + ".server");
        var ziele = befehl.vorschlaege(serverSender, new String[]{""});
        assertTrue(ziele.contains("server"));
        assertTrue(ziele.stream().noneMatch("self"::equals));
        var filter = befehl.vorschlaege(serverSender, new String[]{"server", "filter:"});
        assertTrue(filter.contains("filter:freezes"));
    }

    @Test
    void serverMitNamenServerWirdAlsExpliziterScopeVorgeschlagen() {
        var config = mock(BridgeKonfiguration.class);
        when(config.bekannteServer()).thenReturn(List.of("server", "lobby"));
        var befehl = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "ban", "punish.ban", true, config);
        var flags = befehl.vorschlaege(sender("punish.ban"), new String[]{"Steve", "5m", "Grund", "--s"});
        assertTrue(flags.contains("--server=server"));
        assertTrue(flags.stream().noneMatch("--server"::equals));
    }

    private static CommandSender sender(String recht) {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenAnswer(anfrage ->
                recht.equals(anfrage.getArgument(0)));
        return sender;
    }

    private static BridgeBefehlWeiterleitung weiterleitung(String befehl, String recht) {
        return new BridgeBefehlWeiterleitung(mock(KanalClient.class), befehl, recht, true, null);
    }

    @Test
    void unbanIpSchlaegtKeineSpielernamenVor() {
        BridgeBefehlWeiterleitung befehl = weiterleitung("unban-ip", "punish.unbanip");
        CommandSender sender = sender("punish.unbanip");

        assertEquals(List.of(), befehl.vorschlaege(sender, new String[]{""}));
        assertEquals(List.of(), befehl.vorschlaege(sender, new String[]{"Max"}));
    }

    @Test
    void untimeoutIpSchlaegtKeineSpielernamenVor() {
        BridgeBefehlWeiterleitung befehl = weiterleitung("untimeout-ip", "punish.untimeoutip");
        CommandSender sender = sender("punish.untimeoutip");

        assertEquals(List.of(), befehl.vorschlaege(sender, new String[]{""}));
    }

    @Test
    void unmuteIpSchlaegtAktiveIpsVor() {
        BridgeBefehlWeiterleitung befehl = weiterleitung("unmute-ip", "punish.unmuteip");
        IpMuteCache cache = new IpMuteCache();
        cache.ersetzeAlle(List.of(new Protokoll.IpMuteEintrag("203.0.113.7", "Test", "Tester",
                System.currentTimeMillis(), System.currentTimeMillis() + 600_000L, "global")));
        befehl.mitStrafCaches(null, null, null, cache);

        List<String> vorschlaege = befehl.vorschlaege(sender("punish.unmuteip"), new String[]{"203"});

        assertEquals(List.of("203.0.113.7"), vorschlaege);
    }

    @Test
    void statusVervollstaendigungBietetKeineKicksAn() {
        BridgeBefehlWeiterleitung befehl = weiterleitung("punish-status", "punish.status");

        List<String> vorschlaege = befehl.vorschlaege(sender("punish.status"),
                new String[]{"Ziel", "filter:"});

        assertTrue(vorschlaege.stream().noneMatch(v -> v.toLowerCase().contains("kicks")),
                "filter:kicks gehört nicht zum Status-Befehl: " + vorschlaege);
        assertTrue(vorschlaege.contains("filter:bans"), "Andere Filter bleiben verfügbar: " + vorschlaege);
    }

    @Test
    void historyVervollstaendigungBietetKicksAn() {
        BridgeBefehlWeiterleitung befehl = weiterleitung("punish-history", "punish.history");

        List<String> vorschlaege = befehl.vorschlaege(sender("punish.history"),
                new String[]{"Ziel", "filter:"});

        assertTrue(vorschlaege.contains("filter:kicks"), "History bietet Kicks weiter an: " + vorschlaege);
    }
}

package de.lightrixx.punish.velocity;

import com.mojang.brigadier.CommandDispatcher;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.command.PunishCommand;
import de.lightrixx.punish.service.MessageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BridgeSicherheitRegressionTest {

    @Test
    void expliziterScopeVorSilentErhaeltKeinenZusaetzlichenStandardScope() {
        var sender = mock(de.lightrixx.punish.core.BefehlsSender.class);
        when(sender.istSpieler()).thenReturn(true);
        when(sender.herkunft()).thenReturn("lobby");

        assertArrayEquals(new String[]{"Steve", "5m", "Test", "--survival", "-s"},
                VelocityBefehle.zuArgs(sender, "Steve 5m Test --survival -s"));
        assertArrayEquals(new String[]{"Steve", "5m", "Test", "-s", "--lobby"},
                VelocityBefehle.zuArgs(sender, "Steve 5m Test -s"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"kick,ekick,true", "ban,tempban,true", "ban-ip,banip,true",
            "unban-ip,pardon-ip,true", "mute,emute,true", "pardon,unban,true", "kick-all,kickall,true",
            "kick,ekick,false", "ban,tempban,false", "ban-ip,banip,false",
            "unban-ip,pardon-ip,false", "mute,emute,false", "pardon,unban,false", "kick-all,kickall,false"})
    void proxyRegistriertDirekteStrafBefehleNurBeiAktivemSchalter(
            String name, String alias, boolean ueberschreiben) throws Exception {
        var manager = mock(com.velocitypowered.api.command.CommandManager.class);
        var builder = mock(com.velocitypowered.api.command.CommandMeta.Builder.class, RETURNS_SELF);
        var meta = mock(com.velocitypowered.api.command.CommandMeta.class);
        when(manager.metaBuilder(name)).thenReturn(builder);
        when(builder.build()).thenReturn(meta);
        var befehl = mock(de.lightrixx.punish.command.PunishCommand.class);
        when(befehl.uebernimmtFremdeBefehle()).thenReturn(ueberschreiben);
        var nachrichten = mock(de.lightrixx.punish.service.MessageService.class);
        registriereBefehl(manager, nachrichten, name, List.of(alias), befehl);

        var aliase = org.mockito.ArgumentCaptor.forClass(String[].class);
        verify(builder).aliases(aliase.capture());
        var namen = java.util.List.of(aliase.getValue());
        var erwartetePunishNamen = alias.equals("unban")
                ? java.util.Set.of("punish:pardon", "punish:unban") : java.util.Set.of("punish:" + name);
        assertEquals(erwartetePunishNamen, namen.stream().filter(label -> label.startsWith("punish:"))
                .collect(java.util.stream.Collectors.toSet()));
        assertEquals(ueberschreiben || alias.equals("unban"), namen.contains(alias));
        for (String label : java.util.List.of(name, alias)) {
            assertEquals(ueberschreiben, namen.contains("minecraft:" + label));
            assertEquals(ueberschreiben, namen.contains("essentials:" + label));
            assertEquals(ueberschreiben, namen.contains("bukkit:" + label));
        }
        var registriert = org.mockito.ArgumentCaptor.forClass(com.velocitypowered.api.command.BrigadierCommand.class);
        verify(manager).register(eq(meta), registriert.capture());
        var dispatcher = new com.mojang.brigadier.CommandDispatcher<com.velocitypowered.api.command.CommandSource>();
        dispatcher.getRoot().addChild(registriert.getValue().getNode());
        var quelle = mock(com.velocitypowered.api.command.CommandSource.class);
        when(befehl.sichtbarFuer(any())).thenReturn(true);
        when(befehl.hatRecht(any(), any())).thenReturn(true);
        assertEquals(1, dispatcher.execute(name + " Notch Grund", quelle));
        verify(befehl).ausfuehren(any(), org.mockito.AdditionalMatchers.aryEq(new String[]{"Notch", "Grund"}));

        clearInvocations(befehl);
        when(befehl.hatRecht(any(), any())).thenReturn(false);
        assertEquals(0, dispatcher.execute(name + " Notch Grund", quelle));
        verify(befehl, never()).ausfuehren(any(), any());
        verify(nachrichten).senden(any(), eq(de.lightrixx.punish.core.MessageKeys.KEIN_RECHT));
    }

    @Test
    void proxySchlaegtStufeAmEndeDesGrundesVor() throws Exception {
        var manager = mock(CommandManager.class);
        var builder = mock(CommandMeta.Builder.class, RETURNS_SELF);
        var meta = mock(CommandMeta.class);
        when(manager.metaBuilder("verstoss")).thenReturn(builder);
        when(builder.build()).thenReturn(meta);
        var befehl = mock(PunishCommand.class);
        when(befehl.sichtbarFuer(any())).thenReturn(true);
        when(befehl.vervollstaendigen(any(), aryEq(new String[]{"add", "Steve", "Spam", "im", "Chat", "l"})))
                .thenReturn(List.of("level=low"));
        registriereBefehl(manager, mock(MessageService.class), "verstoss", List.of(), befehl);

        var registriert = ArgumentCaptor.forClass(BrigadierCommand.class);
        verify(manager).register(eq(meta), registriert.capture());
        var dispatcher = new CommandDispatcher<CommandSource>();
        dispatcher.getRoot().addChild(registriert.getValue().getNode());
        String basis = "verstoss add Steve Spam im Chat ";
        String eingabe = basis + "l";
        var vorschlaege = dispatcher.getCompletionSuggestions(
                dispatcher.parse(eingabe, mock(CommandSource.class))).get().getList();
        assertEquals(1, vorschlaege.size());
        assertEquals("level=low", vorschlaege.getFirst().getText());
        assertEquals(basis + "level=low", vorschlaege.getFirst().apply(eingabe));
    }

    private static void registriereBefehl(CommandManager manager, MessageService nachrichten,
                                           String name, List<String> aliase, PunishCommand befehl) throws Exception {
        registriereBefehl(manager, nachrichten, name, aliase, befehl, mock(ProxyServer.class));
    }

    private static void registriereBefehl(CommandManager manager, MessageService nachrichten,
                                         String name, List<String> aliase, PunishCommand befehl,
                                         ProxyServer proxy) throws Exception {
        var registrieren = VelocityBefehle.class.getDeclaredMethod("registrar",
                CommandManager.class, PunishVelocity.class, ProxyServer.class,
                MessageService.class, String.class, List.class, PunishCommand.class);
        registrieren.setAccessible(true);
        var plugin = mock(PunishVelocity.class);
        when(plugin.guiBefehle()).thenReturn(new GuiBefehle());
        registrieren.invoke(null, manager, plugin, proxy,
                nachrichten, name, aliase, befehl);
    }

    @Test
    void zusaetzlicheServerVorschlaegeEnthaltenKeinUngueltigesServerFlag() throws Exception {
        var manager = mock(CommandManager.class);
        var builder = mock(CommandMeta.Builder.class, RETURNS_SELF);
        var meta = mock(CommandMeta.class);
        when(manager.metaBuilder("ban")).thenReturn(builder);
        when(builder.build()).thenReturn(meta);
        var befehl = mock(PunishCommand.class);
        when(befehl.sichtbarFuer(any())).thenReturn(true);
        when(befehl.unterstuetztScope()).thenReturn(true);
        var proxy = mock(ProxyServer.class);
        var server = mock(com.velocitypowered.api.proxy.server.RegisteredServer.class);
        var info = mock(com.velocitypowered.api.proxy.server.ServerInfo.class);
        when(server.getServerInfo()).thenReturn(info);
        when(info.getName()).thenReturn("server");
        when(proxy.getAllServers()).thenReturn(List.of(server));
        registriereBefehl(manager, mock(MessageService.class), "ban", List.of(), befehl, proxy);
        var registriert = ArgumentCaptor.forClass(BrigadierCommand.class);
        verify(manager).register(eq(meta), registriert.capture());
        var dispatcher = new CommandDispatcher<CommandSource>();
        dispatcher.getRoot().addChild(registriert.getValue().getNode());
        var flags = dispatcher.getCompletionSuggestions(
                dispatcher.parse("ban Steve 5m Grund --s", mock(CommandSource.class))).get().getList()
                .stream().map(com.mojang.brigadier.suggestion.Suggestion::getText).toList();
        assertTrue(flags.contains("--server=server"));
        assertFalse(flags.contains("--server"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"punish-status", "punish-status Ziel"})
    void fehlgeschlageneSpeicherungMeldetFehlerStattBefehlserfolg(String eingabe) throws Exception {
        var manager = mock(CommandManager.class);
        var builder = mock(CommandMeta.Builder.class, RETURNS_SELF);
        var meta = mock(CommandMeta.class);
        when(manager.metaBuilder("punish-status")).thenReturn(builder);
        when(builder.build()).thenReturn(meta);
        var befehl = mock(PunishCommand.class);
        when(befehl.sichtbarFuer(any())).thenReturn(true);
        when(befehl.hatRecht(any(), any())).thenReturn(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("Speichern fehlgeschlagen"))
                .when(befehl).ausfuehren(any(), any());
        var nachrichten = mock(MessageService.class);
        registriereBefehl(manager, nachrichten, "punish-status", List.of(), befehl);
        var registriert = ArgumentCaptor.forClass(BrigadierCommand.class);
        verify(manager).register(eq(meta), registriert.capture());
        var dispatcher = new CommandDispatcher<CommandSource>();
        dispatcher.getRoot().addChild(registriert.getValue().getNode());

        assertEquals(0, dispatcher.execute(eingabe, mock(CommandSource.class)));
        verify(nachrichten).senden(any(), eq(de.lightrixx.punish.core.MessageKeys.AKTION_FEHLGESCHLAGEN));
    }

    @Test
    @DisplayName("P1: BEFEHL_AUSFUEHREN-Allowlist blockt RCE (luckperms/op/stop)")
    void allowlistBlocktRce() {
        assertEquals("punish.chatfilter.sync", BrueckenBefehle.bridgeErlaubnisFuer("/chatfilter SYNC"));
        assertEquals("punish.chatfilter", BrueckenBefehle.bridgeErlaubnisFuer("chatfilter off"));
        assertNull(BrueckenBefehle.bridgeErlaubnisFuer("chatfilter sync off"));
        assertEquals("punish.pardon", BrueckenBefehle.bridgeErlaubnisFuer("pardon Notch"));
        assertEquals("punish.pardon", BrueckenBefehle.bridgeErlaubnisFuer("/pardon Notch"));
        assertEquals("punish.pardon", BrueckenBefehle.bridgeErlaubnisFuer("unban Notch"));
        assertEquals("punish.ban", BrueckenBefehle.bridgeErlaubnisFuer("ban Notch 7d Spam"));
        assertNull(BrueckenBefehle.bridgeErlaubnisFuer("luckperms user test permission set punish.* true"),
                "LuckPerms darf nie via Bridge");
        assertNull(BrueckenBefehle.bridgeErlaubnisFuer("op Notch"), "op darf nie via Bridge");
        assertNull(BrueckenBefehle.bridgeErlaubnisFuer("stop"), "stop darf nie via Bridge");
        assertNull(BrueckenBefehle.bridgeErlaubnisFuer("say hi"), "say darf nie via Bridge");
        assertNull(BrueckenBefehle.bridgeErlaubnisFuer(""), "leer darf nie");
        assertNull(BrueckenBefehle.bridgeErlaubnisFuer(null), "null darf nie");
        assertEquals("punish.ban", BrueckenBefehle.bridgeErlaubnisFuer("velocity:ban Notch 7d x"),
                "Namespace-Präfix muss gestrippt werden");
        assertEquals("punish.version", BrueckenBefehle.bridgeErlaubnisFuer("punish-version"));
        assertEquals("punish.version", BrueckenBefehle.bridgeErlaubnisFuer("psversion"));
        assertEquals("punish.help", BrueckenBefehle.bridgeErlaubnisFuer("punish-help"));
        assertEquals("punish.help", BrueckenBefehle.bridgeErlaubnisFuer("pshelp"));
    }

    @Test
    @DisplayName("P2: Abgewiesene Bridge-Aktion meldet kein-recht an den Spieler")
    void abgewieseneAktionMeldetSpieler() {
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var logger = mock(org.slf4j.Logger.class);
        var muteRepository = mock(de.lightrixx.punish.storage.MuteRepository.class);
        var nachrichten = mock(de.lightrixx.punish.service.MessageService.class);
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        java.util.UUID uuid = java.util.UUID.randomUUID();
        when(spieler.getUsername()).thenReturn("SpielerX");
        when(spieler.hasPermission("punish.timeout")).thenReturn(false);
        when(proxy.getPlayer(uuid)).thenReturn(java.util.Optional.of(spieler));
        var kanal = new BrueckenKanal(mock(PunishVelocity.class), proxy, logger, muteRepository, null);
        kanal.setMessageService(nachrichten);
        kanal.fuehreAus(uuid, "timeout Notch 30m Spam");
        verify(nachrichten).senden(any(de.lightrixx.punish.core.BefehlsSender.class),
                org.mockito.ArgumentMatchers.eq(de.lightrixx.punish.core.MessageKeys.KEIN_RECHT));
    }

    @Test
    @DisplayName("S2: SnakeYAML SafeConstructor lehnt !!-Tags ab")
    void safeConstructorLehntTagsAb(@TempDir File ordner) throws Exception {
        SnakeYamlSpeicher speicher = new SnakeYamlSpeicher();
        File datei = new File(ordner, "boese.yml");
        String boese = "exploit: !!javax.script.ScriptEngineManager [null]\n";
        Files.writeString(datei.toPath(), boese, StandardCharsets.UTF_8);
        Map<String, Object> geladen = speicher.laden(datei);
        assertTrue(geladen.isEmpty(), "!!-Tags dürfen nie instanziiert werden, Datei muss quarantäniert/leer sein");
    }

    @Test
    @DisplayName("Refresh-HELLO ist leichtgewichtig: Voll-Sync nur beim ersten/alten Kontakt")
    void helloRefreshOhneVollSync() {
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var logger = mock(org.slf4j.Logger.class);
        var muteRepository = mock(de.lightrixx.punish.storage.MuteRepository.class);
        var kanal = new BrueckenKanal(mock(PunishVelocity.class), proxy, logger, muteRepository, null);
        assertTrue(kanal.vollSyncFaellig("lobby", 1000L));
        kanal.merkeVollSync("lobby", 1000L);
        assertFalse(kanal.vollSyncFaellig("lobby", 2000L),
                "Refresh innerhalb 30 Min darf keinen Voll-Sync auslösen");
        assertTrue(kanal.vollSyncFaellig("survival", 2000L),
                "anderer Server braucht eigenen Voll-Sync");
        kanal.merkeVollSync("survival", 2000L);
        assertTrue(kanal.vollSyncFaellig("lobby",
                1000L + BrueckenKanal.VOLL_SYNC_INTERVALL_MILLIS + 1L));
    }

    @Test
    @DisplayName("P3: MUTE_SYNC-Roundtrip bleibt kodierbar")
    void muteSyncRoundtrip() throws Exception {
        var eintraege = new java.util.ArrayList<de.lightrixx.punish.net.Protokoll.MuteEintrag>();
        for (int i = 0; i < 10; i++) {
            eintraege.add(new de.lightrixx.punish.net.Protokoll.MuteEintrag(
                    java.util.UUID.randomUUID(), "Spieler" + i, "Spam", "Mod",
                    1000L, 2000L, "global"));
        }
        byte[] paket = de.lightrixx.punish.net.Protokoll.muteSync(eintraege);
        assertTrue(paket.length > 0);
        var gelesen = de.lightrixx.punish.net.Protokoll.leseMuteSync(
                de.lightrixx.punish.net.Protokoll.paket(paket).nutzdaten());
        assertEquals(10, gelesen.size());
    }

    @Test
    @DisplayName("P3: Voll-Sync über der Chunk-Grenze behält Mutes, IP-Mutes und Rahmen")
    void chunkSyncHaeltMutesUndRahmen() throws Exception {
        long jetzt = System.currentTimeMillis();
        var muteRepo = mock(de.lightrixx.punish.storage.MuteRepository.class);
        var ipMuteRepo = mock(de.lightrixx.punish.storage.IpMuteRepository.class);
        var banRepo = mock(de.lightrixx.punish.storage.BanRepository.class);
        var timeoutRepo = mock(de.lightrixx.punish.storage.TimeoutRepository.class);
        var freezeRepo = mock(de.lightrixx.punish.storage.FreezeRepository.class);

        java.util.UUID muteUuid = java.util.UUID.randomUUID();
        when(muteRepo.alle()).thenReturn(java.util.List.of(
                new de.lightrixx.punish.model.MuteRecord(muteUuid, "SpielerM", "Spam", "Mod",
                        jetzt - 1000L, jetzt + 1_000_000L,
                        de.lightrixx.punish.model.ServerScope.global())));
        when(ipMuteRepo.alle()).thenReturn(java.util.List.of(
                new de.lightrixx.punish.model.IpMuteRecord("10.9.9.9", "Spam", "Mod",
                        jetzt - 1000L, jetzt + 1_000_000L)));

        java.util.List<de.lightrixx.punish.model.BanRecord> banns = new java.util.ArrayList<>();
        for (int i = 0; i < 205; i++) {
            banns.add(new de.lightrixx.punish.model.BanRecord(java.util.UUID.randomUUID(),
                    "Gebannt" + i, "Grund", "Mod", jetzt - 1000L, jetzt + 1_000_000L, false));
        }
        when(banRepo.alle()).thenReturn(banns);
        when(timeoutRepo.alle()).thenReturn(java.util.List.of());
        when(freezeRepo.alle()).thenReturn(java.util.List.of());

        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var kanal = new BrueckenKanal(mock(PunishVelocity.class), proxy,
                mock(org.slf4j.Logger.class), muteRepo, ipMuteRepo);
        kanal.setBanRepository(banRepo);
        kanal.setTimeoutRepository(timeoutRepo);
        kanal.setFreezeRepository(freezeRepo);
        kanal.setBridgeSecrets(java.util.Map.of("lobby", "punish-test-secret-lange"));

        var ziel = mock(com.velocitypowered.api.proxy.server.RegisteredServer.class);
        var info = mock(com.velocitypowered.api.proxy.server.ServerInfo.class);
        when(info.getName()).thenReturn("lobby");
        when(ziel.getServerInfo()).thenReturn(info);
        var tunnel = TunnelTestHilfe.verbinde(kanal, ziel, "punish-test-secret-lange");
        java.util.List<byte[]> rahmen = new java.util.ArrayList<>();
        when(ziel.sendPluginMessage(
                any(com.velocitypowered.api.proxy.messages.ChannelIdentifier.class),
                any(byte[].class))).thenAnswer(einwurf -> {
                    rahmen.add(de.lightrixx.punish.net.TunnelSignatur.pruefenUndAbziehen(
                            TunnelTestHilfe.innen(tunnel, einwurf.getArgument(1, byte[].class)),
                            de.lightrixx.punish.net.TunnelSignatur.schluesselAus("punish-test-secret-lange",
                                    de.lightrixx.punish.net.TunnelSignatur.Richtung.PROXY_ZU_BRIDGE)));
                    return true;
                });

        assertTrue(kanal.mutePushAn(ziel), "Voll-Sync muss als erfolgreich gelten");

        java.util.Set<java.util.UUID> gesendeteMutes = new java.util.HashSet<>();
        java.util.Set<String> gesendeteIpMutes = new java.util.HashSet<>();
        int beginn = 0;
        int ende = 0;
        int bannRahmen = 0;
        for (byte[] roh : rahmen) {
            var paket = de.lightrixx.punish.net.Protokoll.paket(roh);
            switch (paket.typ()) {
                case de.lightrixx.punish.net.Protokoll.SYNC_BEGIN -> {
                    beginn++;
                    gesendeteMutes.clear();
                    gesendeteIpMutes.clear();
                }
                case de.lightrixx.punish.net.Protokoll.SYNC_END -> ende++;
                case de.lightrixx.punish.net.Protokoll.MUTE_SETZEN -> gesendeteMutes.add(
                        de.lightrixx.punish.net.Protokoll.leseMute(paket.nutzdaten()).uuid());
                case de.lightrixx.punish.net.Protokoll.MUTE_SYNC -> de.lightrixx.punish.net.Protokoll
                        .leseMuteSync(paket.nutzdaten()).forEach(
                                eintrag -> gesendeteMutes.add(eintrag.uuid()));
                case de.lightrixx.punish.net.Protokoll.IP_MUTE_SETZEN -> gesendeteIpMutes.add(
                        de.lightrixx.punish.net.Protokoll.leseIpMute(paket.nutzdaten()).ip());
                case de.lightrixx.punish.net.Protokoll.IP_MUTE_SYNC -> de.lightrixx.punish.net.Protokoll
                        .leseIpMuteSync(paket.nutzdaten()).forEach(
                                eintrag -> gesendeteIpMutes.add(eintrag.ip()));
                case de.lightrixx.punish.net.Protokoll.BAN_SETZEN -> bannRahmen++;
                default -> {
                }
            }
        }
        assertTrue(beginn >= 1, "Chunk-Sync muss einen SYNC_BEGIN senden");
        assertEquals(beginn, ende, "Jeder SYNC_BEGIN braucht ein passendes SYNC_END");
        assertTrue(gesendeteMutes.contains(muteUuid),
                "Ein vorhandener Mute darf im Voll-Sync nicht verloren gehen");
        assertTrue(gesendeteIpMutes.contains("10.9.9.9"),
                "Ein vorhandener IP-Mute darf im Voll-Sync nicht verloren gehen");
        assertEquals(205, bannRahmen, "Jeder Bann muss einzeln im Rahmen stehen");
        assertTrue(rahmen.size() > 206, "Gechunkter Sync muss mehr Rahmen als Einträge senden");
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 1, 200})
    void schrumpfenderMuteBestandWirdTrotzdemVollstaendigSynchronisiert(int verbleibend) throws Exception {
        var repo = mock(de.lightrixx.punish.storage.MuteRepository.class);
        var mutes = new java.util.ArrayList<de.lightrixx.punish.model.MuteRecord>();
        for (int i = 0; i < 201; i++) {
            mutes.add(new de.lightrixx.punish.model.MuteRecord(java.util.UUID.randomUUID(),
                    "Spieler" + i, "Grund", "Mod", 1L, Long.MAX_VALUE,
                    de.lightrixx.punish.model.ServerScope.global()));
        }
        when(repo.alle()).thenReturn(mutes).thenReturn(mutes.subList(0, verbleibend));
        var kanal = new BrueckenKanal(mock(PunishVelocity.class), mock(ProxyServer.class),
                mock(org.slf4j.Logger.class), repo);
        kanal.setBridgeSecrets(Map.of("lobby", "punish-test-secret-lange"));
        var server = mock(com.velocitypowered.api.proxy.server.RegisteredServer.class);
        var info = mock(com.velocitypowered.api.proxy.server.ServerInfo.class);
        when(info.getName()).thenReturn("lobby");
        when(server.getServerInfo()).thenReturn(info);
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, "punish-test-secret-lange");
        var typen = new java.util.ArrayList<Integer>();
        when(server.sendPluginMessage(any(), any(byte[].class))).thenAnswer(inv -> {
            typen.add(de.lightrixx.punish.net.Protokoll.paket(de.lightrixx.punish.net.TunnelSignatur.pruefenUndAbziehen(
                    TunnelTestHilfe.innen(tunnel, inv.getArgument(1, byte[].class)),
                    de.lightrixx.punish.net.TunnelSignatur.schluesselAus("punish-test-secret-lange",
                            de.lightrixx.punish.net.TunnelSignatur.Richtung.PROXY_ZU_BRIDGE))).typ());
            return true;
        });
        assertTrue(kanal.mutePushAn(server));
        assertEquals(201L, typen.stream().filter(t -> t == de.lightrixx.punish.net.Protokoll.MUTE_SETZEN).count());
        typen.clear();
        assertTrue(kanal.mutePushAn(server));
        assertEquals(1L, typen.stream().filter(t -> t == de.lightrixx.punish.net.Protokoll.SYNC_BEGIN).count());
        assertEquals(verbleibend, typen.stream().filter(t -> t == de.lightrixx.punish.net.Protokoll.MUTE_SETZEN).count());
        assertEquals(de.lightrixx.punish.net.Protokoll.SYNC_END, typen.getLast());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 1, 2, 206})
    void fehlenderSyncRahmenWirdNichtAlsErfolgGemeldet(int fehlerBei) throws Exception {
        var repo = mock(de.lightrixx.punish.storage.MuteRepository.class);
        var mutes = new java.util.ArrayList<de.lightrixx.punish.model.MuteRecord>();
        for (int i = 0; i < 205; i++) {
            mutes.add(new de.lightrixx.punish.model.MuteRecord(java.util.UUID.randomUUID(),
                    "Spieler" + i, "Grund", "Mod", 1L, Long.MAX_VALUE,
                    de.lightrixx.punish.model.ServerScope.global()));
        }
        when(repo.alle()).thenReturn(mutes);
        var kanal = new BrueckenKanal(mock(PunishVelocity.class),
                mock(com.velocitypowered.api.proxy.ProxyServer.class), mock(org.slf4j.Logger.class), repo);
        kanal.setBridgeSecrets(Map.of("lobby", "punish-test-secret-lange"));
        var server = mock(com.velocitypowered.api.proxy.server.RegisteredServer.class);
        var info = mock(com.velocitypowered.api.proxy.server.ServerInfo.class);
        when(info.getName()).thenReturn("lobby");
        when(server.getServerInfo()).thenReturn(info);
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, "punish-test-secret-lange");
        var nummer = new java.util.concurrent.atomic.AtomicInteger();
        var gesendet = new java.util.ArrayList<Integer>();
        when(server.sendPluginMessage(any(), any(byte[].class))).thenAnswer(inv -> {
            int nr = nummer.getAndIncrement();
            int typ = de.lightrixx.punish.net.Protokoll.paket(de.lightrixx.punish.net.TunnelSignatur.pruefenUndAbziehen(
                    TunnelTestHilfe.innen(tunnel, inv.getArgument(1, byte[].class)),
                    de.lightrixx.punish.net.TunnelSignatur.schluesselAus("punish-test-secret-lange",
                            de.lightrixx.punish.net.TunnelSignatur.Richtung.PROXY_ZU_BRIDGE))).typ();
            if (nr == fehlerBei) {
                return false;
            }
            gesendet.add(typ);
            return true;
        });
        assertFalse(kanal.mutePushAn(server));
        assertFalse(gesendet.contains(de.lightrixx.punish.net.Protokoll.SYNC_END),
                "Ein unvollständiger Snapshot darf nicht übernommen werden");
    }

    private static StrafListener listener(com.velocitypowered.api.proxy.ProxyServer proxy,
            de.lightrixx.punish.service.IpTimeoutService ipTimeout) {
        return listener(proxy, ipTimeout, mock(de.lightrixx.punish.service.MuteService.class),
                null, mock(VelocityKonfiguration.class));
    }

    private static StrafListener listener(com.velocitypowered.api.proxy.ProxyServer proxy,
            de.lightrixx.punish.service.IpTimeoutService ipTimeout,
            de.lightrixx.punish.service.MuteService mutes,
            de.lightrixx.punish.service.IpMuteService ipMutes, VelocityKonfiguration config) {
        return listener(proxy, ipTimeout, mutes, ipMutes, config,
                mock(de.lightrixx.punish.service.MessageService.class),
                mock(de.lightrixx.punish.core.AuftragsPlaner.class),
                mock(de.lightrixx.punish.storage.PlayerCache.class));
    }

    private static StrafListener listener(com.velocitypowered.api.proxy.ProxyServer proxy,
            de.lightrixx.punish.service.IpTimeoutService ipTimeout,
            de.lightrixx.punish.service.MuteService mutes, de.lightrixx.punish.service.IpMuteService ipMutes,
            VelocityKonfiguration config, de.lightrixx.punish.service.MessageService nachrichten,
            de.lightrixx.punish.core.AuftragsPlaner planer, de.lightrixx.punish.storage.PlayerCache spielerCache) {
        return new StrafListener(proxy, mock(org.slf4j.Logger.class),
                spielerCache,
                mock(de.lightrixx.punish.service.BanService.class),
                mock(de.lightrixx.punish.service.IpBanService.class),
                mock(de.lightrixx.punish.service.TimeoutService.class),
                mutes, ipMutes, ipTimeout,
                mock(de.lightrixx.punish.service.AutoBannService.class),
                config, nachrichten, planer,
                mock(de.lightrixx.punish.storage.BanRepository.class), mock(BrueckenKanal.class));
    }

    @Test
    void lokalerMuteVerhindertKeineGlobaleVorabMigration() throws Exception {
        var mutes = mock(de.lightrixx.punish.service.MuteService.class);
        var uuid = java.util.UUID.randomUUID();
        var vorabUuid = java.util.UUID.nameUUIDFromBytes("OfflinePlayer:Steve".getBytes(StandardCharsets.UTF_8));
        var vorab = new de.lightrixx.punish.model.MuteRecord(vorabUuid, "Steve", "Vorab", "Mod",
                1L, Long.MAX_VALUE, de.lightrixx.punish.model.ServerScope.global());
        when(mutes.istIrgendwoGemutet(uuid)).thenReturn(true);
        when(mutes.findeVorabMuteNachName("Steve", uuid)).thenReturn(java.util.Optional.of(vorab));
        var listener = listener(mock(ProxyServer.class), null, mutes, null, mock(VelocityKonfiguration.class));
        var migration = StrafListener.class.getDeclaredMethod("migriereVorab",
                java.util.UUID.class, String.class, long.class);
        migration.setAccessible(true);
        migration.invoke(listener, uuid, "Steve", System.currentTimeMillis());
        verify(mutes).migriereVorabMute(vorabUuid, uuid, "Steve");
    }

    @Test
    void serverIpTimeoutBlockiertNichtDenGesamtenProxyLogin() throws Exception {
        var ipTimeout = mock(de.lightrixx.punish.service.IpTimeoutService.class);
        long jetzt = System.currentTimeMillis();
        var serverTimeout = new de.lightrixx.punish.model.IpTimeoutRecord(
                "1.2.3.4", "Test", "Mod", jetzt - 1000L, jetzt + 60_000L,
                de.lightrixx.punish.model.ServerScope.ausSpeicherwert("survival"));
        when(ipTimeout.findeWirksamOhneCleanup("1.2.3.4", "unbekannt", jetzt))
                .thenReturn(java.util.Optional.of(serverTimeout));
        when(ipTimeout.baueIpTimeoutScreen(serverTimeout, jetzt))
                .thenReturn(net.kyori.adventure.text.Component.text("Gesperrt"));
        var listener = listener(mock(com.velocitypowered.api.proxy.ProxyServer.class), ipTimeout);
        var pruefung = StrafListener.class.getDeclaredMethod("loginSperre",
                java.util.UUID.class, String.class, String.class, long.class);
        pruefung.setAccessible(true);
        assertNull(pruefung.invoke(listener, java.util.UUID.randomUUID(), "Steve", "1.2.3.4", jetzt));
        verify(ipTimeout).findeAbdeckend("1.2.3.4", de.lightrixx.punish.model.ServerScope.global());
        org.mockito.Mockito.verify(ipTimeout, org.mockito.Mockito.never())
                .findeWirksamOhneCleanup(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void dossierBenoetigtRechteFuerAlleEnthaltenenDaten() {
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var player = mock(com.velocitypowered.api.proxy.Player.class);
        var uuid = java.util.UUID.randomUUID();
        when(proxy.getPlayer(uuid)).thenReturn(java.util.Optional.of(player));
        var rechte = new java.util.HashSet<>(java.util.List.of(
                "punish.gui", "punish.status", "punish.history", "punish.reports"));
        when(player.hasPermission(any())).thenAnswer(inv -> rechte.contains(inv.getArgument(0, String.class)));
        var empfang = new TunnelEmpfang(proxy, mock(org.slf4j.Logger.class),
                mock(de.lightrixx.punish.storage.PlayerCache.class), mock(de.lightrixx.punish.core.AuftragsPlaner.class),
                mock(BrueckenKanal.class), null);
        assertTrue(empfang.darfGuiSehen(uuid, de.lightrixx.punish.net.Protokoll.GUI_DOSSIER, "Steve"));
        rechte.remove("punish.reports");
        assertFalse(empfang.darfGuiSehen(uuid, de.lightrixx.punish.net.Protokoll.GUI_DOSSIER, "Steve"));
    }

    @Test
    void guiRechteWerdenVomProxyAufgeloestUndWiderrufen() {
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var player = mock(com.velocitypowered.api.proxy.Player.class);
        var uuid = java.util.UUID.randomUUID();
        when(proxy.getPlayer(uuid)).thenReturn(java.util.Optional.of(player));
        var rechte = new java.util.HashSet<>(java.util.List.of("punish.gui", "punish.mute"));
        when(player.hasPermission(any())).thenAnswer(inv -> rechte.contains(inv.getArgument(0, String.class)));
        var dienst = new GuiBrueckenDienst(proxy, mock(org.slf4j.Logger.class), mock(VelocityKonfiguration.class),
                mock(de.lightrixx.punish.storage.PlayerCache.class),
                mock(de.lightrixx.punish.storage.BanRepository.class),
                mock(de.lightrixx.punish.storage.MuteRepository.class),
                mock(de.lightrixx.punish.storage.TimeoutRepository.class),
                null, null, null, null, null, null, null);
        var anfrage = new de.lightrixx.punish.net.Protokoll.GuiAnfrage(7L, uuid,
                de.lightrixx.punish.net.Protokoll.GUI_RECHTE, "", "", 1, "");
        var antwort = dienst.beantworte(anfrage);
        assertTrue(antwort.erfolg());
        assertEquals(java.util.Set.of("punish.gui", "punish.mute"), antwort.eintraege().stream()
                .map(de.lightrixx.punish.net.Protokoll.GuiZeile::titel).collect(java.util.stream.Collectors.toSet()));
        rechte.clear();
        assertFalse(dienst.beantworte(anfrage).erfolg());
        assertTrue(dienst.beantworte(anfrage).eintraege().isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(com.velocitypowered.api.permission.Tristate.class)
    void ausdruecklichesNeinWirdNichtDurchWildcardUeberschrieben(
            com.velocitypowered.api.permission.Tristate wert) {
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        when(spieler.getPermissionValue("punish.gui")).thenReturn(wert);
        when(spieler.hasPermission("punish.gui")).thenReturn(wert == com.velocitypowered.api.permission.Tristate.TRUE);
        when(spieler.hasPermission("punish.*")).thenReturn(true);
        assertEquals(wert != com.velocitypowered.api.permission.Tristate.FALSE,
                new VelocitySender(spieler).hatRecht("punish.gui"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void verpassteBroadcastsWerdenNurBeimLoginUndNurBisZumLoginNachgesendet(boolean getrennt) {
        var uuid = java.util.UUID.randomUUID();
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var player = mock(com.velocitypowered.api.proxy.Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getUsername()).thenReturn("Team");
        when(player.getRemoteAddress()).thenReturn(new java.net.InetSocketAddress("127.0.0.1", 12345));
        when(proxy.getPlayer(uuid)).thenReturn(java.util.Optional.of(player))
                .thenReturn(getrennt ? java.util.Optional.empty() : java.util.Optional.of(player));
        var config = mock(VelocityKonfiguration.class);
        when(config.verpassteBroadcastsAktiv()).thenReturn(true);
        when(config.praefix()).thenReturn("[Test]");
        when(config.verpasstePrefix()).thenReturn("[Verpasst] ");
        when(config.verpassteKopf()).thenReturn("Nachsendung");
        var planer = mock(de.lightrixx.punish.core.AuftragsPlaner.class);
        var spielerCache = mock(de.lightrixx.punish.storage.PlayerCache.class);
        when(spielerCache.finden(uuid)).thenReturn(java.util.Optional.of(
                new de.lightrixx.punish.model.CachedPlayer(uuid, "Team", "127.0.0.1", 1L)));
        var listener = listener(proxy, null, mock(de.lightrixx.punish.service.MuteService.class),
                null, config, mock(de.lightrixx.punish.service.MessageService.class), planer, spielerCache);
        var ablage = mock(de.lightrixx.punish.storage.VerpassteBroadcastsRepository.class);
        var verzeichnis = mock(de.lightrixx.punish.core.SpielerVerzeichnis.class);
        when(verzeichnis.hatRecht(org.mockito.ArgumentMatchers.eq(uuid), any())).thenReturn(true);
        when(verzeichnis.onlineSpieler(uuid)).thenReturn(java.util.Optional.of(
                new de.lightrixx.punish.core.OnlineSpieler(uuid, "Team", "127.0.0.1", false)));
        when(ablage.cursorFuer(uuid)).thenReturn(java.util.Optional.of(1L));
        var snapshot = new java.util.ArrayList<>(java.util.stream.LongStream.rangeClosed(1, 5001)
                .mapToObj(i -> new de.lightrixx.punish.model.VerpassteNachricht(i, "mute", "Eintrag " + i, 2L)).toList());
        when(ablage.momentaufnahme()).thenReturn(snapshot);
        var broadcast = mock(de.lightrixx.punish.service.BroadcastService.class);
        listener.setVerpasstNachsendung(ablage, verzeichnis, broadcast);
        listener.onLogin(new com.velocitypowered.api.event.connection.LoginEvent(player));
        long liveZeit = System.currentTimeMillis();
        snapshot.add(new de.lightrixx.punish.model.VerpassteNachricht(5002L, "mute", "Live", liveZeit));
        var lobby = server("lobby");
        var survival = server("survival");
        listener.onServerConnected(new com.velocitypowered.api.event.player.ServerConnectedEvent(player, lobby, null));
        listener.onServerConnected(new com.velocitypowered.api.event.player.ServerConnectedEvent(player, survival, lobby));
        var aufgaben = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(planer, org.mockito.Mockito.times(3)).spaeter(aufgaben.capture(), eq(20L));
        aufgaben.getAllValues().getFirst().run();
        var texte = new java.util.ArrayList<String>();
        org.mockito.Mockito.mockingDetails(player).getInvocations().stream()
                .filter(aufruf -> aufruf.getMethod().getName().equals("sendMessage"))
                .map(aufruf -> (net.kyori.adventure.text.Component) aufruf.getArgument(0))
                .map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize)
                .forEach(texte::add);
        assertFalse(texte.stream().anyMatch(text -> text.contains("Live")));
        assertEquals(getrennt ? 0L : 5001L, texte.stream().filter(text -> text.contains("Eintrag ")).count());
        assertEquals(getrennt ? 0L : 2L, texte.stream().filter(text -> text.contains("Nachsendung")).count());
        if (getrennt) {
            verify(ablage, org.mockito.Mockito.never()).cursorSetzen(any(), org.mockito.ArgumentMatchers.anyLong());
        } else {
            verify(ablage).cursorSetzen(org.mockito.ArgumentMatchers.eq(uuid),
                    org.mockito.ArgumentMatchers.longThat(wert -> wert < liveZeit));
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"lobby", "survival"})
    void lokalerMuteWirdNurAmBetroffenenBackendAngekuendigt(String zielserver) {
        var uuid = java.util.UUID.randomUUID();
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var player = mock(com.velocitypowered.api.proxy.Player.class);
        var verbindung = mock(com.velocitypowered.api.proxy.ServerConnection.class);
        var ziel = server(zielserver);
        var serverInfo = ziel.getServerInfo();
        when(verbindung.getServerInfo()).thenReturn(serverInfo);
        when(player.getCurrentServer()).thenReturn(java.util.Optional.of(verbindung));
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getUsername()).thenReturn("Steve");
        when(proxy.getPlayer(uuid)).thenReturn(java.util.Optional.of(player));
        var planer = mock(de.lightrixx.punish.core.AuftragsPlaner.class);
        var nachrichten = mock(de.lightrixx.punish.service.MessageService.class);
        var mutes = mock(de.lightrixx.punish.service.MuteService.class);
        long jetzt = System.currentTimeMillis();
        var mute = new de.lightrixx.punish.model.MuteRecord(uuid, "Steve", "Spam", "Mod",
                jetzt, jetzt + 60_000L, de.lightrixx.punish.model.ServerScope.server("survival"));
        when(mutes.findeAktivenMuteFuer(eq(uuid), org.mockito.ArgumentMatchers.anyLong(), eq("survival")))
                .thenReturn(java.util.Optional.of(mute));
        var listener = listener(proxy, null, mutes, null, mock(VelocityKonfiguration.class),
                nachrichten, planer, mock(de.lightrixx.punish.storage.PlayerCache.class));

        listener.onServerConnected(new com.velocitypowered.api.event.player.ServerConnectedEvent(player, ziel, null));
        var aufgabe = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(planer).spaeter(aufgabe.capture(), eq(20L));
        aufgabe.getValue().run();

        verify(nachrichten, org.mockito.Mockito.times(zielserver.equals("survival") ? 1 : 0))
                .senden(any(), eq(de.lightrixx.punish.core.MessageKeys.ZIEL_GEMUTET),
                        org.mockito.ArgumentMatchers.argThat(ph -> "survival".equals(ph.get("scope"))));
    }

    @Test
    void diagnoseBehauptetOhneHelloOderSecretsKeineBridgeAnbindung() throws Exception {
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var server = java.util.List.of(server("lobby"), server("survival"));
        when(proxy.getAllServers()).thenReturn(server);
        var config = mock(VelocityKonfiguration.class);
        var kanal = mock(BrueckenKanal.class);
        var methode = VelocityBefehle.class.getDeclaredMethod("diagnoseKontext",
                com.velocitypowered.api.proxy.ProxyServer.class, VelocityKonfiguration.class,
                BrueckenKanal.class, de.lightrixx.punish.storage.IoExecutor.class);
        methode.setAccessible(true);
        for (int anzahl = 0; anzahl <= 2; anzahl++) {
            when(kanal.bridgeVersionen()).thenReturn(switch (anzahl) {
                case 0 -> java.util.Map.of();
                case 1 -> java.util.Map.of("lobby", "4.0");
                default -> java.util.Map.of("lobby", "4.0", "survival", "4.0");
            });
            when(kanal.gemeldeteBridges()).thenReturn(switch (anzahl) {
                case 0 -> java.util.Set.of();
                case 1 -> java.util.Set.of("lobby");
                default -> java.util.Set.of("lobby", "survival");
            });
            for (String secret : java.util.List.of("", "kurz", "123456789012345", "1234567890123456",
                    " 1234567890123456 ")) {
                when(config.brueckenSecrets()).thenReturn(secret.isEmpty() ? java.util.Map.of()
                        : java.util.Map.of("lobby", secret, "survival", secret));
                var kontext = (de.lightrixx.punish.command.PunishDiagnosticsCommand.Kontext)
                        methode.invoke(null, proxy, config, kanal, null);
                assertEquals(anzahl == 2 && secret.trim().length() >= 16, kontext.bridgeOk());
                assertTrue(kontext.bridgeDetail().contains(anzahl + "/2"));
                assertFalse(kontext.bridgeDetail().contains("verbunden"));
            }
        }
    }

    @Test
    @DisplayName("Diagnose zählt HELLOs auch bei gemischt geschriebenen Velocity-Servernamen")
    void diagnoseZaehltHelloUnabhaengigVonDerSchreibweise() throws Exception {
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var lobby = server("Lobby");
        var survival = server("Survival");
        when(proxy.getAllServers()).thenReturn(java.util.List.of(lobby, survival));
        var config = mock(VelocityKonfiguration.class);
        when(config.brueckenSecrets()).thenReturn(java.util.Map.of(
                "lobby", "1234567890123456", "survival", "1234567890123456"));
        var repo = mock(de.lightrixx.punish.storage.MuteRepository.class);
        when(repo.alle()).thenReturn(java.util.List.of());
        var kanal = new BrueckenKanal(mock(PunishVelocity.class), proxy,
                mock(org.slf4j.Logger.class), repo);
        kanal.setBridgeSecrets(config.brueckenSecrets());
        when(lobby.sendPluginMessage(any(), any(byte[].class))).thenReturn(true);
        when(survival.sendPluginMessage(any(), any(byte[].class))).thenReturn(true);
        kanal = org.mockito.Mockito.spy(kanal);
        org.mockito.Mockito.doReturn(new Object()).when(kanal).transportSitzung(lobby);
        org.mockito.Mockito.doReturn(new Object()).when(kanal).transportSitzung(survival);
        kanal.beantworteHello(lobby, "lobby", de.lightrixx.punish.net.Protokoll.VERSION,
                "4.0", "bridge");
        kanal.beantworteHello(survival, "survival", de.lightrixx.punish.net.Protokoll.VERSION,
                "4.0", "bridge");

        var methode = VelocityBefehle.class.getDeclaredMethod("diagnoseKontext",
                com.velocitypowered.api.proxy.ProxyServer.class, VelocityKonfiguration.class,
                BrueckenKanal.class, de.lightrixx.punish.storage.IoExecutor.class);
        methode.setAccessible(true);
        var kontext = (de.lightrixx.punish.command.PunishDiagnosticsCommand.Kontext)
                methode.invoke(null, proxy, config, kanal, null);

        assertTrue(kontext.bridgeOk());
        assertTrue(kontext.bridgeDetail().contains("2/2"), kontext.bridgeDetail());
    }
    private static com.velocitypowered.api.proxy.server.RegisteredServer server(String name) {
        var server = mock(com.velocitypowered.api.proxy.server.RegisteredServer.class);
        var info = mock(com.velocitypowered.api.proxy.server.ServerInfo.class);
        when(info.getName()).thenReturn(name);
        when(server.getServerInfo()).thenReturn(info);
        return server;
    }

    private static StrafListener serverwechselListener(de.lightrixx.punish.service.TimeoutService timeouts) {
        return new StrafListener(mock(com.velocitypowered.api.proxy.ProxyServer.class),
                mock(org.slf4j.Logger.class), mock(de.lightrixx.punish.storage.PlayerCache.class),
                mock(de.lightrixx.punish.service.BanService.class),
                mock(de.lightrixx.punish.service.IpBanService.class), timeouts,
                mock(de.lightrixx.punish.service.MuteService.class),
                mock(de.lightrixx.punish.service.AutoBannService.class),
                mock(VelocityKonfiguration.class), mock(de.lightrixx.punish.service.MessageService.class),
                mock(de.lightrixx.punish.core.AuftragsPlaner.class),
                mock(de.lightrixx.punish.storage.BanRepository.class), mock(BrueckenKanal.class));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void serversperreTrenntNurBeimErstbeitritt(boolean bereitsVerbunden) {
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        var uuid = java.util.UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(uuid);
        var timeouts = mock(de.lightrixx.punish.service.TimeoutService.class);
        long jetzt = System.currentTimeMillis();
        var timeout = new de.lightrixx.punish.model.TimeoutRecord(uuid, "Steve", "Test", "Mod",
                jetzt - 1000L, jetzt + 60_000L, de.lightrixx.punish.model.ServerScope.server("survival"));
        when(timeouts.findeWirksamOhneCleanup(org.mockito.ArgumentMatchers.eq(uuid),
                org.mockito.ArgumentMatchers.eq("survival"), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(java.util.Optional.of(timeout));
        var grund = net.kyori.adventure.text.Component.text("Gesperrt");
        when(timeouts.baueTimeoutScreen(org.mockito.ArgumentMatchers.eq(timeout),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(grund);
        var event = new com.velocitypowered.api.event.player.ServerPreConnectEvent(
                spieler, server("survival"), bereitsVerbunden ? server("lobby") : null);

        serverwechselListener(timeouts).onPreConnect(event);

        assertFalse(event.getResult().isAllowed());
        if (bereitsVerbunden) {
            verify(spieler, org.mockito.Mockito.never()).disconnect(any());
            verify(spieler).sendMessage(grund);
        } else {
            verify(spieler).disconnect(grund);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void nichtLesbarerServernameBeachtetSchutzmodus(boolean failClosed) {
        var config = mock(VelocityKonfiguration.class);
        when(config.schutzFailClosed()).thenReturn(failClosed);
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        when(spieler.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        var ziel = server("survival");
        var event = new com.velocitypowered.api.event.player.ServerPreConnectEvent(spieler, ziel, server("lobby"));
        when(ziel.getServerInfo()).thenThrow(new IllegalStateException("Ziel nicht erreichbar"));
        var listener = listener(mock(ProxyServer.class), null,
                mock(de.lightrixx.punish.service.MuteService.class), null, config);

        listener.onPreConnect(event);

        assertEquals(!failClosed, event.getResult().isAllowed());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void nichtLesbareSpielerdatenBeachtenSchutzmodus(boolean failClosed) {
        var config = mock(VelocityKonfiguration.class);
        when(config.schutzFailClosed()).thenReturn(failClosed);
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        var event = new com.velocitypowered.api.event.connection.LoginEvent(spieler);
        when(spieler.getUniqueId()).thenThrow(new IllegalStateException("Spieler getrennt"));
        var listener = listener(mock(ProxyServer.class), null,
                mock(de.lightrixx.punish.service.MuteService.class), null, config);

        listener.onLogin(event);

        assertEquals(!failClosed, event.getResult().isAllowed());
    }

    @Test
    void fehlerhafterTimeoutTextDarfBestaetigteSperreNichtAufheben() {
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        var uuid = java.util.UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(uuid);
        var timeouts = mock(de.lightrixx.punish.service.TimeoutService.class);
        when(timeouts.findeWirksamOhneCleanup(org.mockito.ArgumentMatchers.eq(uuid),
                org.mockito.ArgumentMatchers.eq("survival"), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(java.util.Optional.of(mock(de.lightrixx.punish.model.TimeoutRecord.class)));
        when(timeouts.baueTimeoutScreen(any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new IllegalStateException("Text fehlt"));
        var event = new com.velocitypowered.api.event.player.ServerPreConnectEvent(spieler, server("survival"));

        serverwechselListener(timeouts).onPreConnect(event);

        assertFalse(event.getResult().isAllowed());
        verify(spieler).disconnect(any());
    }

    @Test
    void umgeleiteterZielserverWirdGeprueft() {
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        var uuid = java.util.UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(uuid);
        var timeouts = mock(de.lightrixx.punish.service.TimeoutService.class);
        var ziel = server("survival");
        var event = new com.velocitypowered.api.event.player.ServerPreConnectEvent(
                spieler, server("lobby"), server("lobby"));
        event.setResult(com.velocitypowered.api.event.player.ServerPreConnectEvent.ServerResult.allowed(ziel));

        serverwechselListener(timeouts).onPreConnect(event);

        verify(timeouts).findeWirksamOhneCleanup(org.mockito.ArgumentMatchers.eq(uuid),
                org.mockito.ArgumentMatchers.eq("survival"), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void bereitsVerweigerterServerwechselWirdNichtErneutGeprueft() {
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        when(spieler.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        var timeouts = mock(de.lightrixx.punish.service.TimeoutService.class);
        var event = new com.velocitypowered.api.event.player.ServerPreConnectEvent(spieler, server("survival"));
        event.setResult(com.velocitypowered.api.event.player.ServerPreConnectEvent.ServerResult.denied());

        serverwechselListener(timeouts).onPreConnect(event);

        org.mockito.Mockito.verifyNoInteractions(timeouts);
        verify(spieler, org.mockito.Mockito.never()).disconnect(any());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "mute, UNSIGNED", "mute, SIGNED_WITHOUT_ARGS", "mute, SIGNED_WITH_ARGS", "mute, UNSUPPORTED",
            "ipmute, UNSIGNED", "ipmute, SIGNED_WITHOUT_ARGS", "ipmute, SIGNED_WITH_ARGS", "ipmute, UNSUPPORTED",
            "freeze, UNSIGNED", "freeze, SIGNED_WITHOUT_ARGS", "freeze, SIGNED_WITH_ARGS", "freeze, UNSUPPORTED"
    })
    void proxyBefehleRespektierenStrafenUndSignaturen(String typ,
            com.velocitypowered.api.event.command.CommandExecuteEvent.SignedState signatur) {
        var proxy = mock(com.velocitypowered.api.proxy.ProxyServer.class);
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        var uuid = java.util.UUID.randomUUID();
        when(spieler.getUniqueId()).thenReturn(uuid);
        when(spieler.getRemoteAddress()).thenReturn(new java.net.InetSocketAddress("1.2.3.4", 12345));
        var verbindung = mock(com.velocitypowered.api.proxy.ServerConnection.class);
        var lobby = server("lobby");
        var lobbyInfo = lobby.getServerInfo();
        when(verbindung.getServerInfo()).thenReturn(lobbyInfo);
        when(spieler.getCurrentServer()).thenReturn(java.util.Optional.of(verbindung));
        var mutes = mock(de.lightrixx.punish.service.MuteService.class);
        var ipMutes = mock(de.lightrixx.punish.service.IpMuteService.class);
        var config = mock(VelocityKonfiguration.class);
        var listener = listener(proxy, null, mutes, ipMutes, config);
        when(config.muteBlockierteBefehle()).thenReturn(java.util.List.of("/msg", "/shout*"));
        long jetzt = System.currentTimeMillis();
        var scope = de.lightrixx.punish.model.ServerScope.server("lobby");
        if (typ.equals("mute")) {
            when(mutes.findeAktivenMuteFuer(org.mockito.ArgumentMatchers.eq(uuid),
                    org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.eq("lobby")))
                    .thenReturn(java.util.Optional.of(new de.lightrixx.punish.model.MuteRecord(
                            uuid, "Steve", "Test", "Mod", jetzt, jetzt + 60_000L, scope)));
        } else if (typ.equals("ipmute")) {
            when(ipMutes.findeAktivenMuteFuer(org.mockito.ArgumentMatchers.eq("1.2.3.4"),
                    org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.eq("lobby")))
                    .thenReturn(java.util.Optional.of(new de.lightrixx.punish.model.IpMuteRecord(
                            "1.2.3.4", "Test", "Mod", jetzt, jetzt + 60_000L, scope)));
        } else {
            var freezes = mock(de.lightrixx.punish.service.FreezeService.class);
            when(freezes.findeAktivenFreezeFuer(org.mockito.ArgumentMatchers.eq(uuid),
                    org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.eq("lobby")))
                    .thenReturn(java.util.Optional.of(new de.lightrixx.punish.model.FreezeRecord(
                            uuid, "Steve", "Test", "Mod", jetzt, jetzt + 60_000L, scope)));
            listener.setFreezeService(freezes);
        }
        String befehl = switch (typ) {
            case "mute" -> "  essentials:MsG Steve Hallo";
            case "ipmute" -> "shoutall Hallo";
            default -> "server survival";
        };
        var event = new com.velocitypowered.api.event.command.CommandExecuteEvent(spieler, befehl,
                new com.velocitypowered.api.event.command.CommandExecuteEvent.InvocationInfo(signatur,
                        com.velocitypowered.api.event.command.CommandExecuteEvent.Source.PLAYER));

        listener.onCommand(event);

        if (signatur == com.velocitypowered.api.event.command.CommandExecuteEvent.SignedState.SIGNED_WITH_ARGS) {
            assertTrue(event.getResult().isForwardToServer());
        } else {
            assertFalse(event.getResult().isAllowed());
            assertFalse(event.getResult().isForwardToServer());
        }
        verify(spieler, org.mockito.Mockito.never()).disconnect(any());
    }

    @Test
    void proxyBefehlOhneWirksameStrafeBleibtErlaubt() {
        var listener = listener(mock(com.velocitypowered.api.proxy.ProxyServer.class), null);
        var spieler = mock(com.velocitypowered.api.proxy.Player.class);
        when(spieler.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        var event = new com.velocitypowered.api.event.command.CommandExecuteEvent(spieler, "server lobby");

        listener.onCommand(event);

        assertTrue(event.getResult().isAllowed());
        assertFalse(event.getResult().isForwardToServer());
    }
}

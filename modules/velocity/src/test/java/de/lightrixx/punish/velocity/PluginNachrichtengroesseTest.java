package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.MuteRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PluginNachrichtengroesseTest {
    private static final String SECRET = "langes-test-secret-fuer-groessentest";
    private static final int PAPER_MAXIMUM = 32766;

    @ParameterizedTest
    @ValueSource(strings = {"mute", "ban"})
    void vollSyncMitLangenGruendenErreichtDieBridgeInKleinenPaketen(String typ) throws Exception {
        var mutes = mock(MuteRepository.class);
        var banns = mock(BanRepository.class);
        long jetzt = System.currentTimeMillis();
        String grund = "漢".repeat(1000);
        var uuids = IntStream.range(0, 40).mapToObj(i -> UUID.randomUUID()).toList();
        when(mutes.alle()).thenReturn(typ.equals("mute") ? uuids.stream().map(uuid ->
                new MuteRecord(uuid, "Spieler", grund, "Team", jetzt, jetzt + 60000, ServerScope.global())).toList()
                : List.of());
        when(banns.alle()).thenReturn(typ.equals("ban") ? uuids.stream().map(uuid ->
                new BanRecord(uuid, "Spieler", grund, "Team", jetzt, jetzt + 60000, false, ServerScope.global())).toList()
                : List.of());
        var kanal = new BrueckenKanal(mock(PunishVelocity.class), mock(ProxyServer.class),
                mock(org.slf4j.Logger.class), mutes);
        kanal.setBanRepository(banns);
        kanal.setBridgeSecrets(Map.of("lobby", SECRET));
        var server = server();
        var tunnel = TunnelTestHilfe.verbinde(kanal, server, SECRET);
        var empfangen = new ArrayList<UUID>();
        var arten = new ArrayList<Integer>();
        byte[] key = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
        when(server.sendPluginMessage(any(), any(byte[].class))).thenAnswer(inv -> {
            byte[] roh = inv.getArgument(1);
            assertTrue(roh.length <= PAPER_MAXIMUM, "Plugin-Nachricht: " + roh.length + " Bytes");
            var paket = Protokoll.paket(Protokoll.entrahmeSequenz(
                    TunnelSignatur.pruefenUndAbziehen(TunnelTestHilfe.innen(tunnel, roh), key)).paket());
            arten.add(paket.typ());
            if (paket.typ() == Protokoll.MUTE_SETZEN) {
                var eintrag = Protokoll.leseMute(paket.nutzdaten());
                assertEquals(grund, eintrag.grund());
                empfangen.add(eintrag.uuid());
            } else if (paket.typ() == Protokoll.BAN_SETZEN) {
                var eintrag = Protokoll.leseBan(paket.nutzdaten());
                assertEquals(grund, eintrag.grund());
                empfangen.add(eintrag.uuid());
            }
            return true;
        });

        kanal.beantworteHello(server, "lobby", Protokoll.VERSION, "v4.6.0", "bridge");

        assertTrue(arten.contains(Protokoll.SYNC_BEGIN));
        assertEquals(Protokoll.SYNC_END, arten.getLast());
        assertEquals(uuids, empfangen);
    }

    @Test
    void langeGuiSeitenPassenVollstaendigInDenPluginKanal() throws Exception {
        var zeilen = IntStream.range(0, 90).mapToObj(i -> new Protokoll.GuiZeile(
                "INFO", "漢".repeat(200), i + "漢".repeat(999), "漢".repeat(300), "漢".repeat(200))).toList();
        var alle = new ArrayList<Protokoll.GuiZeile>();
        int seiten = 1;
        for (int seite = 1; seite <= seiten; seite++) {
            var anfrage = new Protokoll.GuiAnfrage(1, UUID.randomUUID(), Protokoll.GUI_KATALOG,
                    "Spieler", "", seite, "");
            var antwort = GuiBrueckenDienst.katalogSeite(anfrage, zeilen);
            byte[] paket = Protokoll.guiAntwort(antwort);
            assertTrue(paket.length <= Protokoll.MAX_PLUGIN_PAKET);
            assertEquals(zeilen.size(), antwort.gesamt());
            assertEquals(seite, antwort.seite());
            alle.addAll(antwort.eintraege());
            seiten = antwort.seiten();
        }
        assertTrue(seiten > 2, "Lange Unicode-Zeilen brauchen kleinere Seiten.");
        assertEquals(zeilen, alle, "Jeder Eintrag muss über die Seitennavigation erreichbar bleiben.");
    }

    @Test
    void guiSeitenReservierenPlatzFuerDenTunnelrahmen() throws Exception {
        var volleZeilen = new ArrayList<Protokoll.GuiZeile>();
        for (int i = 0; i < 18; i++) {
            volleZeilen.add(new Protokoll.GuiZeile("INFO", "t".repeat(200),
                    "d".repeat(1000), "a".repeat(300), "m".repeat(200)));
        }
        for (int fuellung = 800; fuellung <= 1000; fuellung += 20) {
            var alle = new ArrayList<>(volleZeilen);
            alle.add(new Protokoll.GuiZeile("INFO", "t".repeat(80),
                    "d".repeat(fuellung), "", ""));
            int seiten = 1;
            for (int seite = 1; seite <= seiten; seite++) {
                var anfrage = new Protokoll.GuiAnfrage(1, UUID.randomUUID(),
                        Protokoll.GUI_KATALOG, "Spieler", "", seite, "");
                var antwort = GuiBrueckenDienst.katalogSeite(anfrage, alle);
                int groesse = Protokoll.guiAntwort(antwort).length;
                assertTrue(groesse <= Protokoll.MAX_PLUGIN_PAKET - GuiBrueckenDienst.PAKET_RESERVE,
                        "GUI-Seite " + seite + " bei Füllung " + fuellung + ": "
                                + groesse + " Bytes");
                assertEquals(alle.size(), antwort.gesamt());
                seiten = antwort.seiten();
            }
        }
    }

    @Test
    void uebergrosseNachrichtWirdVorPluginVersandAbgewiesen() throws Exception {
        var kanal = new BrueckenKanal(mock(PunishVelocity.class), mock(ProxyServer.class),
                mock(org.slf4j.Logger.class), mock(MuteRepository.class));
        kanal.setBridgeSecrets(Map.of("lobby", SECRET));
        var server = server();
        TunnelTestHilfe.verbinde(kanal, server, SECRET);
        byte[] zuGross = new byte[Protokoll.MAX_PLUGIN_PAKET + 1];
        zuGross[0] = (byte) Protokoll.CONFIG_RELOAD;

        assertThrows(IllegalStateException.class, () -> kanal.sendeAn(server, zuGross));
        verify(server, never()).sendPluginMessage(any(), any(byte[].class));

        kanal.sendeAn(server, Protokoll.configReload());
        verify(server).sendPluginMessage(any(), any(byte[].class));
    }

    private static RegisteredServer server() {
        var server = mock(RegisteredServer.class);
        when(server.getServerInfo()).thenReturn(new ServerInfo("lobby", new java.net.InetSocketAddress("127.0.0.1", 25565)));
        return server;
    }
}

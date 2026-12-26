package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.net.TunnelSitzung;
import de.lightrixx.punish.net.UpdateTransfer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KanalUpdateTest {
    private static final String SECRET = "isolierter-update-test";
    private final byte[] hin = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE);
    private final byte[] zurueck = TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.BRIDGE_ZU_PROXY);
    private final TunnelSitzung proxy = new TunnelSitzung(true, "plugin", hin, zurueck);
    private final Player spieler = mock(Player.class);
    private final Plugin plugin = mock(Plugin.class);
    private final KanalClient client = new KanalClient(plugin, new MuteCache());
    private final ArrayDeque<byte[]> ausgang = new ArrayDeque<>();
    private long sequenz;
    private byte[] daten;
    private UpdateTransfer id;
    private byte[] meta;
    @TempDir Path ordner;

    @BeforeEach
    void anmelden() throws Exception {
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(mock(BukkitScheduler.class));
        when(server.isPrimaryThread()).thenReturn(true);
        when(spieler.getUniqueId()).thenReturn(UUID.randomUUID());
        doReturn(List.of(spieler)).when(server).getOnlinePlayers();
        doAnswer(inv -> ausgang.add(inv.getArgument(2))).when(spieler)
                .sendPluginMessage(eq(plugin), eq(Protokoll.KANAL), any(byte[].class));
        client.mitVariante("bridge");
        client.setTunnelSecret(SECRET);
        client.setUpdateStand("v4.6.4");
        client.sendeHello("Lobby");
        for (int i = 0; i < 2; i++) {
            client.onPluginMessageReceived(Protokoll.KANAL, spieler, proxy.empfangen(ausgang.remove()).antwort());
        }
        var hello = Protokoll.leseHello(lese(Protokoll.HELLO).nutzdaten());
        lese(Protokoll.MODELL_STAND);
        lese(Protokoll.TEXT_STAND);
        lese(Protokoll.UPDATE_STAND);
        sende(Protokoll.helloAck(Protokoll.VERSION, "Lobby", "v4.7.0", hello.sessionId(), true));
        daten = BridgeUpdaterTest.daten("v4.7.0", "bridge");
        id = new UpdateTransfer(UUID.randomUUID(), HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(daten)));
        meta = Protokoll.updateMeta(new Protokoll.UpdateMeta("bridge", "v4.7.0", daten.length,
                id.sha256(), 30000, 1));
    }

    private void aktiviereEmpfang() {
        client.mitUpdateHandler(new JarEmpfaenger(ordner.toFile(), "Eigen.jar", "bridge",
                mock(JarEmpfaenger.Rueckmeldung.class)));
    }

    private void sende(byte[] paket) throws Exception {
        client.onPluginMessageReceived(Protokoll.KANAL, spieler, proxy.senden(
                TunnelSignatur.signieren(Protokoll.rahmeMitSequenz(paket, ++sequenz), hin)));
    }

    private Protokoll.Paket lese(int typ) throws Exception {
        byte[] innen = proxy.empfangen(ausgang.remove()).paket();
        var paket = Protokoll.paket(Protokoll.entrahmeSequenz(
                TunnelSignatur.pruefenUndAbziehen(innen, zurueck)).paket());
        assertEquals(typ, paket.typ());
        return paket;
    }

    private void quittung(boolean ok, UpdateTransfer erwartet) throws Exception {
        var in = lese(Protokoll.UPDATE_QUITTUNG).nutzdaten();
        assertEquals(new Protokoll.UpdateQuittung("bridge", "v4.7.0", ok), Protokoll.leseUpdateQuittung(in));
        assertEquals(erwartet, UpdateTransfer.liesAnhang(in));
    }

    @Test
    void abgeloesterVersuchKannNeuenTransferNichtVeraendern() throws Exception {
        aktiviereEmpfang();
        var alt = new UpdateTransfer(UUID.randomUUID(), id.sha256());
        sende(alt.ergaenze(meta));
        sende(id.ergaenze(meta));
        quittung(false, alt);
        sende(alt.ergaenze(Protokoll.updateBlock(new Protokoll.UpdateBlock("bridge", 0, new byte[]{1}))));
        sende(id.ergaenze(Protokoll.updateBlock(new Protokoll.UpdateBlock("bridge", 0, daten))));
        var fertig = Protokoll.updateFertig(new Protokoll.UpdateFertig("bridge", "v4.7.0", id.sha256(), daten.length));
        sende(alt.ergaenze(fertig));
        assertTrue(ausgang.isEmpty());
        sende(id.ergaenze(fertig));
        quittung(true, id);
        assertEquals("v4.6.4", Protokoll.leseUpdateStand(lese(Protokoll.UPDATE_STAND).nutzdaten()).version());
        assertArrayEquals(daten, Files.readAllBytes(ordner.resolve("Eigen.jar")));
    }

    @Test
    void ohneEmpfaengerErhaltenBeideProtokolleEineAblehnung() throws Exception {
        sende(id.ergaenze(meta));
        quittung(false, id);
        sende(meta);
        quittung(false, null);
    }

    @Test
    void altproxyErhaeltUnveraenderteQuittung() throws Exception {
        aktiviereEmpfang();
        sende(meta);
        sende(Protokoll.updateBlock(new Protokoll.UpdateBlock("bridge", 0, daten)));
        sende(Protokoll.updateFertig(new Protokoll.UpdateFertig("bridge", "v4.7.0", id.sha256(), daten.length)));
        quittung(true, null);
        assertArrayEquals(daten, Files.readAllBytes(ordner.resolve("Eigen.jar")));
    }

    @Test
    void sitzungsendeEntferntOffenenTransfer() throws Exception {
        aktiviereEmpfang();
        sende(id.ergaenze(meta));
        client.abmelden();
        try (var dateien = Files.list(ordner.resolve(".punishsystem"))) {
            assertEquals(0, dateien.count());
        }
        assertTrue(ausgang.isEmpty());
    }
}

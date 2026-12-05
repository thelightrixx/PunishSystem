package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.net.TunnelSitzung;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

final class TunnelTestHilfe {
    static TunnelSitzung verbinde(BrueckenKanal kanal, RegisteredServer server, String secret) throws Exception {
        var tunnel = new TunnelSitzung(false, "plugin",
                TunnelSignatur.schluesselAus(secret, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE),
                TunnelSignatur.schluesselAus(secret, TunnelSignatur.Richtung.BRIDGE_ZU_PROXY));
        var antwort = new java.util.concurrent.atomic.AtomicReference<byte[]>();
        when(server.sendPluginMessage(any(), any(byte[].class))).thenAnswer(inv -> {
            antwort.set(inv.getArgument(1)); return true;
        });
        assertNull(kanal.empfangePlugin(server, tunnel.beginnen()));
        var beweis = tunnel.empfangen(antwort.get()).antwort();
        assertNull(kanal.empfangePlugin(server, beweis));
        assertTrue(tunnel.empfangen(antwort.get()).verbunden());
        when(server.sendPluginMessage(any(), any(byte[].class))).thenReturn(true);
        clearInvocations(server);
        return tunnel;
    }
    static byte[] innen(TunnelSitzung tunnel, byte[] roh) throws Exception {
        return java.util.Objects.requireNonNull(tunnel.empfangen(roh).paket());
    }
}

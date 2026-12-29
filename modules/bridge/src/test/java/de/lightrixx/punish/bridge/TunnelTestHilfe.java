package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.TunnelSignatur;
import de.lightrixx.punish.net.TunnelSitzung;
import static org.junit.jupiter.api.Assertions.*;

/** Die alten Nutzpakettests erhalten nun eine tatsächlich bestätigte äußere Sitzung. */
final class TunnelTestHilfe {
    private static final java.util.Map<KanalClient, TunnelSitzung> PROXYS = new java.util.WeakHashMap<>();
    static org.bukkit.entity.Player traeger() {
        var spieler = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(spieler.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        return spieler;
    }

    static synchronized TunnelSitzung verbinde(KanalClient client, String secret) throws Exception {
        var vorhanden = PROXYS.get(client);
        if (vorhanden != null) { return vorhanden; }
        var feld = KanalClient.class.getDeclaredField("pluginSitzung");
        feld.setAccessible(true);
        var bridge = (TunnelSitzung) feld.get(client);
        var proxy = new TunnelSitzung(true, "plugin",
                TunnelSignatur.schluesselAus(secret, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE),
                TunnelSignatur.schluesselAus(secret, TunnelSignatur.Richtung.BRIDGE_ZU_PROXY));
        var challenge = proxy.empfangen(bridge.beginnen()).antwort();
        var beweis = bridge.empfangen(challenge).antwort();
        var ack = proxy.empfangen(beweis).antwort();
        assertTrue(bridge.empfangen(ack).verbunden());
        PROXYS.put(client, proxy);
        return proxy;
    }
    static byte[] nachAussen(KanalClient client, String secret, byte[] signiert) throws Exception {
        return verbinde(client, secret).senden(signiert);
    }
    static byte[] nachInnen(KanalClient client, String secret, byte[] roh) throws Exception {
        return java.util.Objects.requireNonNull(verbinde(client, secret).empfangen(roh).paket());
    }
}

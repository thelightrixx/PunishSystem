package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.net.StrafSyncProtokoll;
import de.lightrixx.punish.net.TunnelSignatur;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class StrafAbgleichTest {
    private static final String SECRET = "isolierter-test-strafabgleich";
    private final MuteCache mutes = new MuteCache();
    private final IpMuteCache ips = new IpMuteCache();
    private final BanCache banns = new BanCache();
    private final TimeoutCache timeouts = new TimeoutCache();
    private final FreezeCache freezes = new FreezeCache();
    private final KanalClient client = new KanalClient(mock(Plugin.class), mutes, ips, banns, timeouts, freezes);
    private long sequenz;

    StrafAbgleichTest() {
        client.setTunnelSecret(SECRET);
    }

    private void sende(byte[] paket) throws Exception {
        byte[] innen = TunnelSignatur.signieren(Protokoll.rahmeMitSequenz(paket, ++sequenz),
                TunnelSignatur.schluesselAus(SECRET, TunnelSignatur.Richtung.PROXY_ZU_BRIDGE));
        client.onPluginMessageReceived(Protokoll.KANAL, (org.bukkit.entity.Player) null, TunnelTestHilfe.nachAussen(client, SECRET, innen));
    }

    static StrafSyncProtokoll.Bestaende stand(String grund) {
        UUID id = UUID.randomUUID();
        return new StrafSyncProtokoll.Bestaende(
                List.of(new Protokoll.MuteEintrag(id, "Ziel", grund, "Team", 1, Long.MAX_VALUE, "global")),
                List.of(new Protokoll.IpMuteEintrag("192.0.2.1", grund, "Team", 1, Long.MAX_VALUE, "global")),
                List.of(new Protokoll.BanEintrag(id, "Ziel", grund, "Team", 1, Long.MAX_VALUE, "global")),
                List.of(new Protokoll.TimeoutEintrag(id, "Ziel", grund, "Team", 1, Long.MAX_VALUE, "global")),
                List.of(new Protokoll.FreezeEintrag(id, "Ziel", grund, "Team", 1, Long.MAX_VALUE, "global")));
    }

    private void pruefe(StrafSyncProtokoll.Bestaende stand) {
        assertEquals(stand.mutes(), mutes.alle());
        assertEquals(stand.ipMutes(), ips.alle());
        assertEquals(stand.banns(), banns.alle());
        assertEquals(stand.timeouts(), timeouts.alle());
        assertEquals(stand.freezes(), freezes.alle());
    }

    @Test
    void alteSammelpaketeErstNachFuenfArtenUebernehmen() throws Exception {
        var neu = stand("neu");
        sende(Protokoll.muteSync(neu.mutes()));
        assertFalse(mutes.istJeSynchronisiert());
        sende(Protokoll.ipMuteSync(neu.ipMutes()));
        sende(Protokoll.timeoutSync(neu.timeouts()));
        sende(Protokoll.freezeSync(neu.freezes()));
        assertTrue(client.vollSyncNoetig());
        assertTrue(mutes.alle().isEmpty());
        sende(Protokoll.muteSync(neu.mutes()));
        sende(Protokoll.ipMuteSync(neu.ipMutes()));
        sende(Protokoll.banSync(neu.banns()));
        sende(Protokoll.timeoutSync(neu.timeouts()));
        sende(Protokoll.freezeSync(neu.freezes()));
        pruefe(neu);
        assertFalse(client.vollSyncNoetig());
    }

    @Test
    void fehlendesPaketLaesstWarmenStandIntaktUndNeueGenerationHoltAuf() throws Exception {
        sende(Protokoll.helloAck(Protokoll.VERSION, "lobby", "v4.7.0", "", true));
        var alt = stand("alt");
        var neu = stand("neu");
        for (byte[] paket : StrafSyncProtokoll.pakete(1, alt, true)) {
            sende(paket);
        }
        pruefe(alt);
        for (int luecke = 0; luecke < 7; luecke++) {
            var pakete = StrafSyncProtokoll.pakete(2 + luecke, neu, true);
            for (int i = 0; i < pakete.size(); i++) {
                if (i != luecke) {
                    sende(pakete.get(i));
                }
                pruefe(alt);
            }
            assertTrue(client.vollSyncNoetig());
        }
        for (byte[] paket : StrafSyncProtokoll.pakete(9, neu, true)) {
            sende(paket);
        }
        pruefe(neu);
        assertFalse(client.vollSyncNoetig());
        for (byte[] paket : StrafSyncProtokoll.pakete(1, alt, true)) {
            sende(paket);
        }
        pruefe(neu);
    }
}

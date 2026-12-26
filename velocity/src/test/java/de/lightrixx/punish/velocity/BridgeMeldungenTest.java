package de.lightrixx.punish.velocity;

import de.lightrixx.punish.net.Protokoll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class BridgeMeldungenTest {
    @Test
    void bestaetigteVormerkungIstNochKeineAktivierung() throws Exception {
        var meldungen = new BridgeMeldungen();
        Object sitzung = new Object();
        var stand = new Protokoll.UpdateStand("v4.6.4", "bridge", "v4.7.0", "HTTPS");
        var paket = Protokoll.paket(Protokoll.updateStand(stand));
        meldungen.empfangen("a", sitzung, Protokoll.leseUpdateStand(paket.nutzdaten()), 0);
        var aktuell = meldungen.lies("a", sitzung, 1);
        assertEquals("v4.6.4", aktuell.version());
        assertTrue(aktuell.detail().contains("v4.7.0 (HTTPS)"));
        assertEquals("unbekannt", meldungen.lies("a", new Object(), 2).version());
        assertFalse(meldungen.lies("a", null, 2).verbunden());
        assertEquals("unbekannt", meldungen.lies("a", sitzung, TimeUnit.MINUTES.toNanos(5)).version());
        var alt = new Protokoll.UpdateStand("v4.7.0", "bridge");
        var neu = Protokoll.leseUpdateStand(Protokoll.paket(Protokoll.updateStand(alt)).nutzdaten());
        assertEquals(alt, neu);
        meldungen.empfangen("a", sitzung, neu, 10);
        assertEquals("v4.7.0", meldungen.lies("a", sitzung, 11).version());
        meldungen.empfangen("a", sitzung, new Protokoll.UpdateStand("unbekannt", ""), 12);
        assertEquals("unbekannt", meldungen.lies("a", sitzung, 13).version());
        assertEquals("unbekannt", meldungen.lies("a", sitzung, 13).variante());
    }
}

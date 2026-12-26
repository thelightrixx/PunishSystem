package de.lightrixx.punish.net;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UpdateTransferTest {
    private final UpdateTransfer id = new UpdateTransfer(UUID.randomUUID(), "ab".repeat(32));

    @Test
    void alterLeserErhaeltUnveraenderteDatenUndPaketPasstAufPluginKanal() throws Exception {
        byte[] daten = new byte[30000];
        var alt = Protokoll.updateBlock(new Protokoll.UpdateBlock("bridge-1.21", 42, daten));
        var erweitert = id.ergaenze(alt);
        assertTrue(erweitert.length <= Protokoll.MAX_PLUGIN_NUTZPAKET);
        var in = Protokoll.paket(erweitert).nutzdaten();
        var block = Protokoll.leseUpdateBlock(in);
        assertEquals(42, block.index());
        assertArrayEquals(daten, block.daten());
        assertEquals(id, UpdateTransfer.liesAnhang(in));
        var ohne = Protokoll.paket(alt).nutzdaten();
        Protokoll.leseUpdateBlock(ohne);
        assertNull(UpdateTransfer.liesAnhang(ohne));
    }

    @Test
    void defekterAnhangWirdNichtAlsAltquittungAkzeptiert() throws Exception {
        byte[] alt = Protokoll.updateQuittung(new Protokoll.UpdateQuittung("bridge", "v4.7.0", true));
        byte[] neu = id.ergaenze(alt);
        for (int laenge = alt.length + 1; laenge <= neu.length + 1; laenge++) {
            var paket = Arrays.copyOf(neu, laenge);
            if (laenge == neu.length) {
                paket[alt.length] ^= 1;
            }
            var in = Protokoll.paket(paket).nutzdaten();
            Protokoll.leseUpdateQuittung(in);
            assertThrows(IOException.class, () -> UpdateTransfer.liesAnhang(in));
        }
    }
}

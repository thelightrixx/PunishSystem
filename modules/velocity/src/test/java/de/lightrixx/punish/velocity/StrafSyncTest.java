package de.lightrixx.punish.velocity;

import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.MuteRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StrafSyncTest {
    @Test
    void ablaufgrenzeGiltAuchBeimUebertragenUndPermanenterBannBleibtErhalten() throws Exception {
        var id = UUID.randomUUID();
        var banns = mock(BanRepository.class);
        var mutes = mock(MuteRepository.class);
        var scope = ServerScope.server("lobby");
        when(banns.alle()).thenReturn(List.of(
                new BanRecord(id, "Alex", "A", "Mod", 1, 100L, false, scope),
                new BanRecord(id, "Alex", "B", "Mod", 1, null, false, ServerScope.global())));
        when(mutes.alle()).thenReturn(List.of(new MuteRecord(id, "Alex", "C", "Mod", 1, 100, scope)));

        assertEquals(2, StrafSync.aktiveBanns(banns, 99).size());
        assertEquals(1, StrafSync.aktiveMutes(mutes, 99).size());
        assertTrue(StrafSync.aktiveMutes(mutes, 100).isEmpty());
        var paket = Protokoll.paket(Protokoll.banSync(StrafSync.aktiveBanns(banns, 100)));
        assertEquals(Protokoll.BAN_SYNC, paket.typ());
        assertEquals(List.of(new Protokoll.BanEintrag(id, "Alex", "B", "Mod", 1, Long.MAX_VALUE, "global")),
                Protokoll.leseBanSync(paket.nutzdaten()));
    }
}

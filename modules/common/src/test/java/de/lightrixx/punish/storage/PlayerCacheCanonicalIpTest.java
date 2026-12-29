package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.CachedPlayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerCacheCanonicalIpTest {

    @Test
    void ipv6VariantenWerdenAlsGleicheIpErkannt(@TempDir File ordner) {
        try (var paar = TestSpielerCache.laden(ordner)) {
            PlayerCache cache = paar.cache();
            UUID alt = UUID.randomUUID();

            cache.aktualisieren(new CachedPlayer(alt, "AltV6",
                    "2001:0DB8:0000:0000:0000:0000:0000:0001", 1000L));

            List<CachedPlayer> treffer = cache.findeNachIp("2001:db8::1");
            assertEquals(1, treffer.size(), "IPv6-Variante muss gefunden werden");
            assertEquals(alt, treffer.getFirst().uuid());

            UUID zweit = UUID.randomUUID();
            cache.aktualisieren(new CachedPlayer(zweit, "ZweitV6", "2001:db8::1", 2000L));
            List<CachedPlayer> langform = cache.findeNachIp("2001:0DB8:0000:0000:0000:0000:0000:0001");
            assertEquals(2, langform.size(), "Beide V6-Einträge müssen gefunden werden");
        }
    }

    @Test
    void unkanonisierbareIp_faelltAufRoheVergleichZurueck(@TempDir File ordner) {
        try (var paar = TestSpielerCache.laden(ordner)) {
            PlayerCache cache = paar.cache();
            cache.aktualisieren(new CachedPlayer(UUID.randomUUID(), "Kaputt", "nicht-eine-ip", 1000L));
            assertEquals(1, cache.findeNachIp("nicht-eine-ip").size());
            assertEquals(0, cache.findeNachIp("andere-zeichenkette").size());
        }
    }
}

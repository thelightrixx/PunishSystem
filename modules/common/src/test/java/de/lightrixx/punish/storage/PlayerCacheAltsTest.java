package de.lightrixx.punish.storage;

import de.lightrixx.punish.model.CachedPlayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerCacheAltsTest {

    @Test
    void vorschlaegeBeachtenAusschluesseLimitUndUmbenennung(@TempDir File ordner) {
        try (var paar = TestSpielerCache.laden(ordner)) {
            var cache = paar.cache();
            var id = UUID.randomUUID();
            cache.aktualisieren(new CachedPlayer(id, "Team", "1.2.3.4", 1000L));
            for (String name : List.of("Teich", "TEICH", "Tee", "Anders")) {
                cache.aktualisieren(new CachedPlayer(UUID.randomUUID(), name, "1.2.3.4", 1000L));
            }
            var auswahl = cache.namensvorschlaege("tE", java.util.Set.of("tEAm"), 25);
            assertEquals(List.of("tee", "teich"), auswahl.stream()
                    .map(n -> n.toLowerCase(java.util.Locale.ROOT)).sorted().toList());
            assertEquals(1, cache.namensvorschlaege("te", java.util.Set.of(), 1).size());
            assertTrue(cache.namensvorschlaege("te", java.util.Set.of(), 0).isEmpty());
            cache.aktualisieren(new CachedPlayer(id, "Neu", "1.2.3.4", 2000L));
            assertTrue(cache.namensvorschlaege("tea", java.util.Set.of(), 10).isEmpty());
            assertEquals(List.of("Neu"), cache.namensvorschlaege("ne", java.util.Set.of(), 10));
        }
    }

    @Test
    void gleicheIp_findetAlleAlts(@TempDir File ordner) {
        try (var paar = TestSpielerCache.laden(ordner)) {
            PlayerCache cache = paar.cache();
            UUID a = UUID.randomUUID();
            UUID b = UUID.randomUUID();
            UUID c = UUID.randomUUID();
            cache.aktualisieren(new CachedPlayer(a, "AltA", "1.2.3.4", 1000L));
            cache.aktualisieren(new CachedPlayer(b, "AltB", "1.2.3.4", 2000L));
            cache.aktualisieren(new CachedPlayer(c, "Solo", "5.6.7.8", 3000L));

            List<CachedPlayer> treffer = cache.findeNachIp("1.2.3.4");
            assertEquals(2, treffer.size());
            assertTrue(treffer.stream().anyMatch(s -> s.uuid().equals(a)));
            assertTrue(treffer.stream().anyMatch(s -> s.uuid().equals(b)));

            List<CachedPlayer> solo = cache.findeNachIp("5.6.7.8");
            assertEquals(1, solo.size());
            assertEquals("Solo", solo.getFirst().name());
        }
    }

    @Test
    void unbekannteIp_wirdIgnoriert(@TempDir File ordner) {
        try (var paar = TestSpielerCache.laden(ordner)) {
            PlayerCache cache = paar.cache();
            cache.aktualisieren(new CachedPlayer(UUID.randomUUID(), "Ghost", "unbekannt", 1000L));
            assertTrue(cache.findeNachIp("unbekannt").isEmpty());
            assertTrue(cache.findeNachIp(null).isEmpty());
            assertTrue(cache.findeNachIp("  ").isEmpty());
            assertTrue(cache.findeNachIp("9.9.9.9").isEmpty());
        }
    }
}

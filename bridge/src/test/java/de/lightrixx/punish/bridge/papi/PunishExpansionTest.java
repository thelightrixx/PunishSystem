package de.lightrixx.punish.bridge.papi;

import de.lightrixx.punish.net.Protokoll;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PunishExpansionTest {

    private static Protokoll.PlatzhalterAntwort antwortMitDetails() {
        long jetzt = System.currentTimeMillis();
        return new Protokoll.PlatzhalterAntwort(1L, true,
                true, jetzt + 60000L, true, Long.MAX_VALUE, false,
                Protokoll.PlatzhalterAntwort.INAKTIV, true, jetzt + 60000L, 1, 2, 2, 1, 5,
                "Spam", "Admin", jetzt - 5000L, "Hacking", "Mod", jetzt - 9000L,
                "", "", 0L, "AFK-Verdacht", "Admin", jetzt - 1000L, 3, 7,
                "Beleidigung", "medium");
    }

    private static PunishExpansion expansionMit(Protokoll.PlatzhalterAntwort antwort,
                                                OfflinePlayer betrachter) {
        Plugin plugin = mock(Plugin.class);
        PlatzhalterCache cache = mock(PlatzhalterCache.class);
        when(cache.stand(null, "Steve")).thenReturn(new PlatzhalterCache.Stand(antwort, antwort == null ? -1L : 0L));
        when(betrachter.getName()).thenReturn("Steve");
        return new PunishExpansion(plugin, cache);
    }

    @Test
    void neueDetailKeysWerdenGemeldet() {
        OfflinePlayer betrachter = mock(OfflinePlayer.class);
        PunishExpansion expansion = expansionMit(antwortMitDetails(), betrachter);

        assertEquals("Spam", expansion.onRequest(betrachter, "mute_reason"));
        assertEquals("Admin", expansion.onRequest(betrachter, "mute_by"));
        assertEquals("Hacking", expansion.onRequest(betrachter, "ban_reason"));
        assertEquals("true", expansion.onRequest(betrachter, "ban_permanent"));
        assertEquals("Permanent", expansion.onRequest(betrachter, "ban_rest"));
        assertEquals("permanent", expansion.onRequest(betrachter, "ban_rest_seconds"));
        assertEquals("false", expansion.onRequest(betrachter, "mute_permanent"));
        assertEquals("AFK-Verdacht", expansion.onRequest(betrachter, "freeze_reason"));
        assertEquals("-", expansion.onRequest(betrachter, "timeout_reason"));
        assertEquals("Beleidigung", expansion.onRequest(betrachter, "warns_last_reason"));
        assertEquals("medium", expansion.onRequest(betrachter, "verstoss_stufe"));
        assertEquals("3", expansion.onRequest(betrachter, "notes"));
        assertEquals("7", expansion.onRequest(betrachter, "history_count"));
    }

    @Test
    void statusUndZaehlerWerdenGemeldet() {
        OfflinePlayer betrachter = mock(OfflinePlayer.class);
        PunishExpansion expansion = expansionMit(antwortMitDetails(), betrachter);

        assertEquals("true", expansion.onRequest(betrachter, "is_punished"));
        assertEquals("3", expansion.onRequest(betrachter, "active_count"));
        assertEquals("frozen", expansion.onRequest(betrachter, "status"));
    }

    @Test
    void legacyCodesWerdenNeutralisiert() {
        long jetzt = System.currentTimeMillis();
        Protokoll.PlatzhalterAntwort antwort = new Protokoll.PlatzhalterAntwort(1L, true,
                true, jetzt + 60000L, true, Long.MAX_VALUE, false,
                Protokoll.PlatzhalterAntwort.INAKTIV, false,
                Protokoll.PlatzhalterAntwort.INAKTIV, 0, 0, 0, 0, 0,
                "§4§lHACKER", "&cSpammer", jetzt - 5000L, "A & B", "Mod", jetzt - 9000L,
                "", "", 0L, "", "", 0L, 0, 0,
                "&aBeleidigung", "medium");
        OfflinePlayer betrachter = mock(OfflinePlayer.class);
        PunishExpansion expansion = expansionMit(antwort, betrachter);

        assertEquals("HACKER", expansion.onRequest(betrachter, "mute_reason"));
        assertEquals("Spammer", expansion.onRequest(betrachter, "mute_by"));
        assertEquals("A & B", expansion.onRequest(betrachter, "ban_reason"));
        assertEquals("Beleidigung", expansion.onRequest(betrachter, "warns_last_reason"));
    }

    @Test
    void fehlendeDatenErgebenLeereWerteMitAusgewiesenemStatus() {
        OfflinePlayer betrachter = mock(OfflinePlayer.class);
        PunishExpansion expansion = expansionMit(null, betrachter);
        for (String schluessel : java.util.List.of("is_punished", "active_count", "status", "mute_reason",
                "mute_since", "mute_rest_seconds", "ban_permanent", "notes", "warns_last_reason", "data_age_seconds")) {
            assertEquals("", expansion.onRequest(betrachter, schluessel), schluessel);
        }
        assertEquals("unavailable", expansion.onRequest(betrachter, "data_status"));
    }

    @Test
    void abgelaufeneCacheStrafenWerdenSofortAlsInaktivAngezeigt() {
        var ablauf = System.currentTimeMillis() - 1000L;
        var antwort = new Protokoll.PlatzhalterAntwort(1L, true,
                true, ablauf, true, ablauf, true, ablauf, true, ablauf,
                0, 0, 0, 0, 0, "Spam", "Mod", 1L, "Bann", "Mod", 1L,
                "Timeout", "Mod", 1L, "Freeze", "Mod", 1L, 0, 0, "", "");
        var spieler = mock(OfflinePlayer.class);
        var expansion = expansionMit(antwort, spieler);
        for (var key : java.util.List.of("muted", "banned", "timeouted", "frozen", "is_punished")) {
            assertEquals("false", expansion.onRequest(spieler, key), key);
        }
        assertEquals("0", expansion.onRequest(spieler, "active_count"));
        assertEquals("clean", expansion.onRequest(spieler, "status"));
        for (var typ : java.util.List.of("mute", "ban", "timeout", "freeze")) {
            for (var detail : java.util.List.of("reason", "by", "since", "rest")) {
                assertEquals("-", expansion.onRequest(spieler, typ + "_" + detail));
            }
            assertEquals("-1", expansion.onRequest(spieler, typ + "_rest_seconds"));
        }
    }

    @Test
    void alteWerteBleibenWaehrendRefreshBeiAllenAbfragenVerfuegbar() {
        var betrachter = mock(OfflinePlayer.class);
        when(betrachter.getName()).thenReturn("Steve");
        var cache = mock(PlatzhalterCache.class);
        var antwort = antwortMitDetails();
        when(cache.stand(null, "Steve")).thenReturn(new PlatzhalterCache.Stand(antwort, 31_000L));
        var expansion = new PunishExpansion(mock(Plugin.class), cache);

        assertEquals("stale", expansion.onRequest(betrachter, "data_status"));
        assertEquals("31", expansion.onRequest(betrachter, "data_age_seconds"));
        assertEquals("true", expansion.onRequest(betrachter, "ban_permanent"));
    }
}

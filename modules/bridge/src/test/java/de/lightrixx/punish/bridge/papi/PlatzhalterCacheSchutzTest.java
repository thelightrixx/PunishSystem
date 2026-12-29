package de.lightrixx.punish.bridge.papi;

import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.net.Protokoll;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlatzhalterCacheSchutzTest {

    private KanalClient kanal;
    private PlatzhalterCache cache;
    private Protokoll.PlatzhalterAntwort antwort;
    private long zeit;
    private final List<Runnable> aufgaben = new ArrayList<>();

    @BeforeEach
    void aufsetzen() {
        var plugin = mock(Plugin.class);
        var server = mock(Server.class);
        var scheduler = mock(BukkitScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.runTaskAsynchronously(eq(plugin), any(Runnable.class))).thenAnswer(aufruf -> {
            aufgaben.add(aufruf.getArgument(1));
            return null;
        });
        kanal = mock(KanalClient.class);
        when(kanal.naechsteGuiId()).thenReturn(1L);
        antwort = mock(Protokoll.PlatzhalterAntwort.class);
        when(antwort.erfolg()).thenReturn(true);
        when(antwort.requestId()).thenReturn(1L);
        when(kanal.fragePlatzhalterAn(any(), anyLong())).thenReturn(antwort);
        cache = new PlatzhalterCache(plugin, kanal, () -> zeit);
    }

    private static Player spieler(String name) {
        var spieler = mock(Player.class);
        when(spieler.getUniqueId()).thenReturn(UUID.randomUUID());
        when(spieler.getName()).thenReturn(name);
        return spieler;
    }

    @Test
    void alterEinstiegBindetAuchBeiFremdemSchluesselDieAnfrageAnDenBetrachter() {
        var team = spieler("Team");
        var anderer = spieler("Anderer");
        cache.aktualisierenAsync(team, "Ziel", anderer.getUniqueId());
        var teamId = team.getUniqueId();
        clearInvocations(team);
        aufgaben.getFirst().run();
        verifyNoInteractions(team);
        verify(kanal).fragePlatzhalterAn(argThat(anfrage -> teamId.equals(anfrage.absenderUuid())), anyLong());
        assertSame(antwort, cache.aktuelle(team, "Ziel"));
        assertNull(cache.aktuelle(anderer, "Ziel"));
    }

    @Test
    void andereBetrachterMuessenEigeneProxyBestaetigungErhalten() {
        var team = spieler("Team");
        var anderer = spieler("Anderer");
        assertNull(cache.aktuelle(team, "Ziel"));
        aufgaben.getFirst().run();
        assertSame(antwort, cache.aktuelle(team, "ziel"));

        assertNull(cache.aktuelle(anderer, "Ziel"));
        assertNull(cache.aktuelle(null, "Ziel"));
        assertEquals(2, aufgaben.size());
        var ablehnung = mock(Protokoll.PlatzhalterAntwort.class);
        when(kanal.fragePlatzhalterAn(argThat(anfrage -> anderer.getUniqueId().equals(anfrage.absenderUuid())), anyLong()))
                .thenReturn(ablehnung);
        aufgaben.get(1).run();

        assertNull(cache.aktuelle(anderer, "Ziel"));
        assertSame(antwort, cache.aktuelle(team, "Ziel"));
    }

    @Test
    void quitEntferntAuchNachNamenGespeicherteAntworten() {
        var spieler = spieler("Team");
        assertNull(cache.aktuelle(spieler, "Ziel"));
        aufgaben.getFirst().run();
        assertSame(antwort, cache.aktuelle(spieler, "Ziel"));

        cache.vergessen(spieler.getUniqueId());

        assertNull(cache.aktuelle(spieler, "Ziel"));
        assertEquals(2, aufgaben.size());
    }

    @Test
    void antwortNachQuitFuelltDenCacheNichtErneut() {
        var spieler = spieler("Team");
        assertNull(cache.aktuelle(spieler, "Ziel"));
        cache.vergessen(spieler.getUniqueId());

        aufgaben.getFirst().run();

        assertNull(cache.aktuelle(spieler, "Ziel"));
        assertEquals(2, aufgaben.size());
    }

    @Test
    void ausfallKennzeichnetDenAltwertUndBegrenztSeineLebensdauer() {
        var team = spieler("Team");
        assertEquals("unavailable", cache.stand(team, "Ziel").aktualitaet());
        aufgaben.getFirst().run();
        zeit = 29_999L;
        assertEquals("fresh", cache.stand(team, "Ziel").aktualitaet());
        assertEquals(1, aufgaben.size());
        when(kanal.fragePlatzhalterAn(any(), anyLong())).thenReturn(null);
        zeit++;
        assertEquals("stale", cache.stand(team, "Ziel").aktualitaet());
        aufgaben.get(1).run();
        zeit += 4_999L;
        assertSame(antwort, cache.aktuelle(team, "Ziel"));
        assertEquals(2, aufgaben.size());
        zeit = 119_999L;
        assertEquals(zeit, cache.stand(team, "Ziel").alterMillis());
        aufgaben.get(2).run();
        zeit++;
        assertNull(cache.aktuelle(team, "Ziel"));
        assertEquals("unavailable", cache.stand(team, "Ziel").aktualitaet());
        assertEquals(-1L, cache.stand(team, "Ziel").alterMillis());
    }

    @Test
    void falscheAnfrageUndWiderspruechlicherAblaufWerdenVerworfen() {
        var team = spieler("Team");
        assertNull(cache.aktuelle(team, "Ziel"));
        when(antwort.requestId()).thenReturn(2L);
        aufgaben.getFirst().run();
        assertNull(cache.aktuelle(team, "Ziel"));
        zeit = 5_000L;
        when(antwort.requestId()).thenReturn(1L);
        when(antwort.banned()).thenReturn(true);
        assertNull(cache.aktuelle(team, "Ziel"));
        aufgaben.get(1).run();
        assertNull(cache.aktuelle(team, "Ziel"));
        zeit += 5_000L;
        when(antwort.banAblauf()).thenReturn(Long.MAX_VALUE);
        assertNull(cache.aktuelle(team, "Ziel"));
        aufgaben.get(2).run();
        assertSame(antwort, cache.aktuelle(team, "Ziel"));
    }
}

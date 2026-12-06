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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlatzhalterCacheSchutzTest {

    private KanalClient kanal;
    private PlatzhalterCache cache;
    private Protokoll.PlatzhalterAntwort antwort;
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
        when(kanal.fragePlatzhalterAn(any(), anyLong())).thenReturn(antwort);
        cache = new PlatzhalterCache(plugin, kanal);
    }

    private static Player spieler(String name) {
        var spieler = mock(Player.class);
        when(spieler.getUniqueId()).thenReturn(UUID.randomUUID());
        when(spieler.getName()).thenReturn(name);
        return spieler;
    }

    @Test
    void andereBetrachterMuessenEigeneProxyBestaetigungErhalten() {
        var team = spieler("Team");
        var anderer = spieler("Anderer");
        assertNull(cache.aktuelle(team, "Ziel"));
        aufgaben.get(0).run();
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
        aufgaben.get(0).run();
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

        aufgaben.get(0).run();

        assertNull(cache.aktuelle(spieler, "Ziel"));
        assertEquals(2, aufgaben.size());
    }
}

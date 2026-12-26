package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.OnlineSpieler;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.VerpassteNachricht;
import de.lightrixx.punish.service.BroadcastService;
import de.lightrixx.punish.storage.VerpassteBroadcastsRepository;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VerpassteBroadcastNachsendungTest {
    @Test
    void fehlerBeimErstenSichernUndFrueherDisconnectVerlierenKeinFenster() {
        var config = mock(VelocityKonfiguration.class);
        when(config.verpassteBroadcastsAktiv()).thenReturn(true);
        var ablage = mock(VerpassteBroadcastsRepository.class);
        var id = UUID.randomUUID();
        when(ablage.cursorInitialisieren(eq(id), anyLong()))
                .thenThrow(new IllegalStateException("Fehler beim Sichern"))
                .thenAnswer(a -> a.getArgument(1));
        var dienst = new VerpassteBroadcastNachsendung(mock(ProxyServer.class),
                LoggerFactory.getLogger(getClass()), config, mock(AuftragsPlaner.class));
        dienst.setDienste(ablage, mock(SpielerVerzeichnis.class));
        var erste = mock(Player.class);
        dienst.merkeLogin(id, erste, 1, 100);
        assertTrue(dienst.entferneLogin(id, erste, 105));
        dienst.merkeLogin(id, mock(Player.class), 105, 110);
        verify(ablage, times(2)).cursorInitialisieren(id, 1);
    }

    @Test
    void reconnectVorVersandUndTeilabbruchBewahrenZustellstand() {
        var config = mock(VelocityKonfiguration.class);
        when(config.verpassteBroadcastsAktiv()).thenReturn(true);
        when(config.praefix()).thenReturn("[Test]");
        when(config.verpasstePrefix()).thenReturn("[Verpasst] ");
        when(config.verpassteKopf()).thenReturn("Nachsendung");
        var proxy = mock(ProxyServer.class);
        var planer = mock(AuftragsPlaner.class);
        var dienste = mock(SpielerVerzeichnis.class);
        var ablage = mock(VerpassteBroadcastsRepository.class);
        var id = UUID.randomUUID();
        var cursor = new AtomicLong(-1L);
        when(ablage.cursorInitialisieren(eq(id), anyLong())).thenAnswer(a -> {
            cursor.compareAndSet(-1, a.getArgument(1));
            return cursor.get();
        });
        when(ablage.cursorFuer(id)).thenAnswer(a -> Optional.of(cursor.get()));
        doAnswer(a -> {
            cursor.set(a.getArgument(1));
            return null;
        }).when(ablage).cursorSetzen(eq(id), anyLong());
        when(ablage.momentaufnahme()).thenReturn(List.of(
                new VerpassteNachricht(2, "mute", "Inhalt B", 10L),
                new VerpassteNachricht(1, "mute", "Inhalt A", 10L)));
        when(dienste.onlineSpieler(id)).thenReturn(Optional.of(new OnlineSpieler(id, "Team", "192.0.2.1", false)));
        when(dienste.hatRecht(eq(id), anyString())).thenReturn(true);
        var aufgaben = new ArrayList<Runnable>();
        doAnswer(a -> {
            aufgaben.add(a.getArgument(0));
            return null;
        }).when(planer).spaeter(any(), eq(20L));
        var dienst = new VerpassteBroadcastNachsendung(proxy, LoggerFactory.getLogger(getClass()), config, planer);
        dienst.setDienste(ablage, dienste);
        var erste = mock(Player.class);
        var zweite = mock(Player.class);
        var dritte = mock(Player.class);
        var sendungen = new ArrayList<String>();
        for (var spieler : List.of(zweite, dritte)) {
            doAnswer(a -> {
                String text = PlainTextComponentSerializer.plainText().serialize(a.getArgument(0));
                if (spieler == zweite && text.contains("Inhalt B")) {
                    throw new IllegalStateException("Zustellung abgebrochen");
                }
                if (text.contains("Inhalt ")) { sendungen.add(text.substring(text.indexOf("Inhalt "))); }
                return null;
            }).when(spieler).sendMessage(any(Component.class));
        }
        dienst.merkeLogin(id, erste, 1, 100);
        dienst.beiServerbeitritt(id, erste);
        assertTrue(dienst.entferneLogin(id, erste, 105));
        when(proxy.getPlayer(id)).thenReturn(Optional.of(zweite));
        dienst.merkeLogin(id, zweite, 105, 110);
        dienst.beiServerbeitritt(id, zweite);
        aufgaben.getFirst().run();
        verifyNoInteractions(erste);
        aufgaben.get(1).run();
        assertEquals(List.of("Inhalt A"), sendungen);
        assertTrue(dienst.entferneLogin(id, zweite, 115));
        assertEquals(1L, cursor.get());
        when(proxy.getPlayer(id)).thenReturn(Optional.of(dritte));
        dienst.merkeLogin(id, dritte, 115, 120);
        dienst.beiServerbeitritt(id, dritte);
        aufgaben.get(2).run();
        assertEquals(List.of("Inhalt A", "Inhalt B"), sendungen);
        assertEquals(119L, cursor.get());
        assertFalse(dienst.entferneLogin(id, zweite, 125));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reconnectSendetNurNochNichtZugestellteMeldungen(boolean ersterAbrufAbgeschlossen) {
        var config = mock(VelocityKonfiguration.class);
        when(config.verpassteBroadcastsAktiv()).thenReturn(true);
        when(config.broadcastAktiv("mute")).thenReturn(true);
        when(config.broadcastNachricht("mute")).thenReturn("%grund%");
        when(config.praefix()).thenReturn("[Test]");
        when(config.verpasstePrefix()).thenReturn("[Verpasst]");
        when(config.verpassteKopf()).thenReturn("Nachsendung");
        var proxy = mock(ProxyServer.class);
        var planer = mock(AuftragsPlaner.class);
        var verzeichnis = mock(SpielerVerzeichnis.class);
        var ablage = mock(VerpassteBroadcastsRepository.class);
        var id = UUID.randomUUID();
        var online = new OnlineSpieler(id, "Team", "192.0.2.1", false);
        var cursor = new AtomicLong(1L);
        var archiv = new ArrayList<VerpassteNachricht>();
        when(ablage.cursorInitialisieren(eq(id), anyLong())).thenAnswer(a -> cursor.get());
        when(ablage.cursorFuer(id)).thenAnswer(a -> Optional.of(cursor.get()));
        doAnswer(a -> {
            cursor.accumulateAndGet(a.getArgument(1), Math::max);
            return null;
        }).when(ablage).cursorSetzen(eq(id), anyLong());
        when(ablage.momentaufnahme()).thenAnswer(a -> List.copyOf(archiv));
        when(ablage.ablegen(eq("mute"), anyString())).thenAnswer(a -> {
            var eintrag = new VerpassteNachricht(archiv.size() + 1L, "mute", a.getArgument(1), 102L);
            archiv.add(eintrag);
            return eintrag;
        });
        when(verzeichnis.onlineSpieler()).thenReturn(List.of(online));
        when(verzeichnis.onlineSpieler(id)).thenReturn(Optional.of(online));
        when(verzeichnis.hatRecht(eq(id), anyString())).thenReturn(true);
        when(verzeichnis.darfDirektAusfuehren()).thenReturn(true);
        var aufgaben = new ArrayList<Runnable>();
        doAnswer(a -> {
            aufgaben.add(a.getArgument(0));
            return null;
        }).when(planer).spaeter(any(), eq(20L));
        var erste = mock(Player.class);
        var zweite = mock(Player.class);
        when(proxy.getPlayer(id)).thenReturn(Optional.of(erste));
        when(erste.isActive()).thenReturn(true);
        when(erste.hasPermission(Permissions.BROADCAST_RECEIVE_ALL.node())).thenReturn(true);
        var live = new ArrayList<String>();
        var nachgesendet = new ArrayList<String>();
        doAnswer(a -> {
            var text = PlainTextComponentSerializer.plainText().serialize(a.getArgument(0));
            if (text.contains("Ungelesen")) {
                throw new IllegalStateException("Live-Versand fehlgeschlagen");
            }
            if (text.contains("Gelesen")) { live.add("Gelesen"); }
            return null;
        }).when(erste).sendMessage(any(Component.class));
        doAnswer(a -> {
            var text = PlainTextComponentSerializer.plainText().serialize(a.getArgument(0));
            if (text.contains("Gelesen")) { nachgesendet.add("Gelesen"); }
            if (text.contains("Ungelesen")) { nachgesendet.add("Ungelesen"); }
            if (text.contains("Alte Meldung")) { nachgesendet.add("Alte Meldung"); }
            return null;
        }).when(zweite).sendMessage(any(Component.class));
        doAnswer(a -> {
            erste.sendMessage(a.<Component>getArgument(1));
            return null;
        }).when(verzeichnis).mitteilen(eq(id), any(Component.class));

        var broadcast = new BroadcastService(config, () -> true, planer, verzeichnis);
        broadcast.mitVerpasstAblage(ablage);
        var dienst = new VerpassteBroadcastNachsendung(proxy, LoggerFactory.getLogger(getClass()), config, planer);
        dienst.setDienste(ablage, verzeichnis);
        broadcast.mitLiveZustellung(dienst::sendeLive);
        if (!ersterAbrufAbgeschlossen) {
            archiv.add(new VerpassteNachricht(1, "mute", "Alte Meldung", 50L));
        }
        dienst.merkeLogin(id, erste, 1, 100);
        dienst.beiServerbeitritt(id, erste);
        if (ersterAbrufAbgeschlossen) { aufgaben.getFirst().run(); }

        broadcast.senden("mute", Map.of("grund", "Gelesen"));
        broadcast.senden("mute", Map.of("grund", "Ungelesen"));
        assertEquals(List.of("Gelesen"), live);
        assertTrue(dienst.entferneLogin(id, erste, 105));

        when(proxy.getPlayer(id)).thenReturn(Optional.of(zweite));
        dienst.merkeLogin(id, zweite, 105, 110);
        dienst.beiServerbeitritt(id, zweite);
        if (!ersterAbrufAbgeschlossen) { aufgaben.getFirst().run(); }
        aufgaben.getLast().run();
        assertEquals(ersterAbrufAbgeschlossen ? List.of("Ungelesen") : List.of("Alte Meldung", "Ungelesen"),
                nachgesendet);
    }

    @Test
    void wartenderLiveVersandWirdJeEmpfaengerMitDemAbrufAbgeglichen() {
        var config = mock(VelocityKonfiguration.class);
        when(config.verpassteBroadcastsAktiv()).thenReturn(true);
        when(config.broadcastAktiv("mute")).thenReturn(true);
        when(config.broadcastNachricht("mute")).thenReturn("Eine Teammeldung");
        when(config.praefix()).thenReturn("[Test]");
        when(config.verpasstePrefix()).thenReturn("[Verpasst]");
        when(config.verpassteKopf()).thenReturn("Nachsendung");
        var proxy = mock(ProxyServer.class);
        var planer = mock(AuftragsPlaner.class);
        var verzeichnis = mock(SpielerVerzeichnis.class);
        var ablage = mock(VerpassteBroadcastsRepository.class);
        var id = UUID.randomUUID();
        var andereId = UUID.randomUUID();
        var erste = mock(Player.class);
        var zweite = mock(Player.class);
        when(proxy.getPlayer(id)).thenReturn(Optional.of(erste));
        when(proxy.getPlayer(andereId)).thenReturn(Optional.of(zweite));
        for (var spieler : List.of(erste, zweite)) {
            when(spieler.isActive()).thenReturn(true);
            when(spieler.hasPermission(Permissions.BROADCAST_RECEIVE_ALL.node())).thenReturn(true);
        }
        var online = new OnlineSpieler(id, "Team", "192.0.2.1", false);
        var andere = new OnlineSpieler(andereId, "AnderesTeam", "192.0.2.2", false);
        when(verzeichnis.onlineSpieler()).thenReturn(List.of(online, andere));
        when(verzeichnis.onlineSpieler(id)).thenReturn(Optional.of(online));
        when(verzeichnis.hatRecht(any(UUID.class), anyString())).thenReturn(true);
        var eintrag = new VerpassteNachricht(1, "mute", "Eine Teammeldung", 90L);
        when(ablage.ablegen("mute", "Eine Teammeldung")).thenReturn(eintrag);
        when(ablage.momentaufnahme()).thenReturn(List.of(eintrag));
        var cursor = new AtomicLong(1L);
        when(ablage.cursorInitialisieren(eq(id), anyLong())).thenAnswer(a -> cursor.get());
        when(ablage.cursorFuer(id)).thenAnswer(a -> Optional.of(cursor.get()));
        when(ablage.cursorFuer(andereId)).thenReturn(Optional.of(99L));
        doAnswer(a -> {
            cursor.set(a.getArgument(1));
            return null;
        }).when(ablage).cursorSetzen(eq(id), anyLong());
        var live = new ArrayList<Runnable>();
        doAnswer(a -> {
            live.add(a.getArgument(0));
            return null;
        }).when(planer).aufgabe(any());
        var nachsendungen = new ArrayList<Runnable>();
        doAnswer(a -> {
            nachsendungen.add(a.getArgument(0));
            return null;
        }).when(planer).spaeter(any(), eq(20L));

        var broadcast = new BroadcastService(config, () -> true, planer, verzeichnis);
        broadcast.mitVerpasstAblage(ablage);
        var dienst = new VerpassteBroadcastNachsendung(proxy, LoggerFactory.getLogger(getClass()), config, planer);
        dienst.setDienste(ablage, verzeichnis);
        broadcast.mitLiveZustellung(dienst::sendeLive);
        broadcast.senden("mute", Map.of());
        dienst.merkeLogin(id, erste, 1, 100);
        dienst.beiServerbeitritt(id, erste);
        nachsendungen.getFirst().run();
        live.getFirst().run();

        for (var spieler : List.of(erste, zweite)) {
            verify(spieler).sendMessage(argThat((Component text) -> text != null
                    && PlainTextComponentSerializer.plainText().serialize(text).contains("Eine Teammeldung")));
        }
    }
}

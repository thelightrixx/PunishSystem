package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModerationsGuiTest {
    GuiBrueckenDienst gui;
    ModerationsDienst moderation;
    VelocityKonfiguration config;
    private final UUID absender = UUID.randomUUID();
    private final UUID ziel = UUID.randomUUID();
    private final Set<String> rechte = new HashSet<>(Set.of("punish.gui"));
    Player spieler;
    private final BanRepository banns = mock(BanRepository.class);
    private final MuteRepository mutes = mock(MuteRepository.class);
    private final TimeoutRepository timeouts = mock(TimeoutRepository.class);
    private final WarnRepository warnungen = mock(WarnRepository.class);
    private final VerstossRepository verstoesse = mock(VerstossRepository.class);
    private final GuiBefehle befehle = new GuiBefehle();
    private final String bindung = Protokoll.GUI_VERSION + ":" + UUID.randomUUID();

    @BeforeEach
    void vorbereiten() {
        var proxy = mock(ProxyServer.class);
        spieler = mock(Player.class);
        when(spieler.getUniqueId()).thenReturn(absender);
        when(spieler.getUsername()).thenReturn("Team");
        when(spieler.getCurrentServer()).thenReturn(Optional.of(mock(com.velocitypowered.api.proxy.ServerConnection.class)));
        when(proxy.getPlayer(absender)).thenReturn(Optional.of(spieler));
        when(spieler.hasPermission(anyString())).thenAnswer(a -> rechte.contains(a.getArgument(0, String.class)));
        var cache = mock(PlayerCache.class);
        when(cache.findenNachName("Spieler")).thenReturn(Optional.of(new CachedPlayer(ziel, "Spieler", "127.0.0.1", 1)));
        config = mock(VelocityKonfiguration.class);
        moderation = mock(ModerationsDienst.class);
        gui = new GuiBrueckenDienst(proxy, LoggerFactory.getLogger(getClass()), config, cache,
                banns, mutes, timeouts,
                mock(IpBanRepository.class), mock(IpMuteRepository.class), mock(IpTimeoutRepository.class),
                verstoesse, warnungen, null, null);
        gui.mitModeration(moderation);
    }

    Protokoll.GuiAntwort anfrage(String typ, String extra) {
        return gui.beantworte(new Protokoll.GuiAnfrage(1, absender, typ, "Spieler", "", 1, extra));
    }

    private Protokoll.GuiAntwort gebunden(String typ, String name, String befehl) {
        return gui.beantworte(new Protokoll.GuiAnfrage(7L, absender, typ, name, bindung, 1, befehl), () -> true);
    }

    @Test
    void zentraleBindetFallnotizenAnRechteUndTransport() {
        gui.mitBefehlen(befehle);
        rechte.addAll(Set.of("punish.fall", "punish.fall.bearbeiten"));
        assertTrue(gebunden(Protokoll.GUI_RECHTE, "", "").erfolg());
        var fall = new ModerationsDienst.Fall(3, ziel, "Spieler", "Chat", 1, false, "", 0, 0, List.of());
        when(moderation.fall(3L)).thenReturn(fall);
        var a = new Protokoll.GuiAnfrage(7L, absender, Protokoll.GUI_ZENTRALE, "NOTIZ", bindung, 1, "3 Prüfen");
        assertFalse(gui.beantworte(a, () -> true, new Object()).erfolg());
        rechte.remove("punish.fall.bearbeiten");
        assertFalse(gui.beantworte(a, () -> true).erfolg());
        verifyNoInteractions(moderation);
        rechte.add("punish.fall.bearbeiten");
        assertTrue(gui.beantworte(a, () -> true).erfolg());
        verify(moderation).eintrag(3L, "Team", "NOTIZ", 0L, "Prüfen");
    }

    @Test
    void akteZeigtNurBerechtigteDaten() {
        gui.mitBefehlen(befehle);
        assertTrue(gebunden(Protokoll.GUI_RECHTE, "", "").erfolg());
        var akte = gebunden(Protokoll.GUI_ZENTRALE, "Spieler", "Spieler");
        assertTrue(akte.erfolg());
        assertEquals(1, akte.eintraege().size());
        assertEquals("Spieler", akte.eintraege().getFirst().titel());
        assertFalse(gebunden(Protokoll.GUI_ZENTRALE, "Strafen", "Banns").erfolg());
        verifyNoInteractions(banns, mutes, warnungen, verstoesse);
    }

    private de.lightrixx.punish.command.PunishCommand registriere(String name, String erfolg) {
        var befehl = mock(de.lightrixx.punish.command.PunishCommand.class);
        when(befehl.sichtbarFuer(any())).thenReturn(true);
        when(befehl.hatRecht(any(), any())).thenAnswer(a -> rechte.contains("punish." + name));
        doAnswer(a -> {
            Protokoll.GuiRueckmeldung sender = a.getArgument(0);
            sender.meldung(erfolg);
            return null;
        }).when(befehl).ausfuehren(any(), any());
        befehle.registriere(name, befehl);
        rechte.add("punish." + name);
        gui.mitBefehlen(befehle);
        assertEquals(bindung, gebunden(Protokoll.GUI_RECHTE, "", "").nachricht());
        return befehl;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"pardon", "unmute", "untimeout"})
    void aufhebenBrauchtAktuelleStrafeUndUnverbrauchteSitzung(String name) {
        var scope = de.lightrixx.punish.model.ServerScope.global();
        var original = new de.lightrixx.punish.model.BanRecord(ziel, "Spieler", "A", "Team", 1, null, false, scope);
        var mute = new de.lightrixx.punish.model.MuteRecord(ziel, "Spieler", "A", "Team", 1, Long.MAX_VALUE, scope);
        var timeout = new de.lightrixx.punish.model.TimeoutRecord(ziel, "Spieler", "A", "Team", 1, Long.MAX_VALUE, scope);
        when(banns.alleFuer(ziel)).thenReturn(List.of(original));
        when(mutes.alleFuer(ziel)).thenReturn(List.of(mute));
        when(timeouts.alleFuer(ziel)).thenReturn(List.of(timeout));
        when(banns.finden(ziel, scope)).thenReturn(Optional.of(new de.lightrixx.punish.model.BanRecord(
                ziel, "Spieler", "B", "Team", 1, null, false, scope)));
        when(mutes.finden(ziel, scope)).thenReturn(Optional.of(new de.lightrixx.punish.model.MuteRecord(
                ziel, "Spieler", "B", "Team", 1, Long.MAX_VALUE, scope)));
        when(timeouts.finden(ziel, scope)).thenReturn(Optional.of(new de.lightrixx.punish.model.TimeoutRecord(
                ziel, "Spieler", "B", "Team", 1, Long.MAX_VALUE, scope)));
        var befehl = registriere(name, de.lightrixx.punish.core.MessageKeys.STRAFE_BESTAETIGT);
        String zeile = name + " Spieler --global";
        var liste = gebunden(Protokoll.GUI_STATUS, "Spieler", "");
        var alt = liste.eintraege().stream().filter(e -> zeile.equals(e.meta())).findFirst().orElseThrow();
        String id = alt.aktion().substring("gui:aufheben:".length());
        assertFalse(gebunden(Protokoll.GUI_AKTION, id, zeile).erfolg());
        verify(befehl, never()).ausfuehren(any(), any());
        when(banns.finden(ziel, scope)).thenReturn(Optional.of(original));
        when(mutes.finden(ziel, scope)).thenReturn(Optional.of(mute));
        when(timeouts.finden(ziel, scope)).thenReturn(Optional.of(timeout));
        var vorschau = gebunden(Protokoll.GUI_AKTION, Protokoll.GUI_VORSCHAU, zeile);
        String aktuell = vorschau.eintraege().getFirst().aktion().substring("gui:aufheben:".length());
        rechte.remove("punish." + name);
        assertFalse(gebunden(Protokoll.GUI_AKTION, aktuell, zeile).erfolg());
        rechte.add("punish." + name);
        assertFalse(gebunden(Protokoll.GUI_AKTION, aktuell, zeile).erfolg());
        verify(befehl, never()).ausfuehren(any(), any());
        var neu = gebunden(Protokoll.GUI_AKTION, Protokoll.GUI_VORSCHAU, zeile);
        String gueltig = neu.eintraege().getFirst().aktion().substring("gui:aufheben:".length());
        var nachWechsel = new Protokoll.GuiAnfrage(8L, absender, Protokoll.GUI_AKTION,
                gueltig, bindung, 1, zeile);
        assertFalse(gui.beantworte(nachWechsel, () -> true, new Object()).erfolg());
        assertTrue(gebunden(Protokoll.GUI_AKTION, gueltig, zeile).erfolg());
        assertFalse(gebunden(Protokoll.GUI_AKTION, gueltig, zeile).erfolg());
        verify(befehl).ausfuehren(any(), org.mockito.AdditionalMatchers.aryEq(
                new String[]{ziel.toString(), "--global"}));
        var zuletzt = gebunden(Protokoll.GUI_AKTION, Protokoll.GUI_VORSCHAU, zeile);
        when(spieler.getCurrentServer()).thenReturn(Optional.of(mock(com.velocitypowered.api.proxy.ServerConnection.class)));
        assertFalse(gebunden(Protokoll.GUI_AKTION,
                zuletzt.eintraege().getFirst().aktion().substring("gui:aufheben:".length()), zeile).erfolg());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {Protokoll.GUI_STATUS, Protokoll.GUI_DOSSIER})
    void lesefehlerErgibtKeineScheinbarVollstaendigeListe(String typ) {
        when(warnungen.finden(ziel)).thenThrow(new IllegalStateException("Warnungen nicht lesbar"))
                .thenReturn(List.of(new de.lightrixx.punish.model.WarnRecord(
                        1, "Spieler", "Grund", "Team", System.currentTimeMillis())));
        var fehler = anfrage(typ, "");
        assertFalse(fehler.erfolg());
        assertTrue(fehler.eintraege().isEmpty());
        var erneut = anfrage(typ, "");
        assertTrue(erneut.erfolg());
        var warnung = erneut.eintraege().stream().filter(e -> e.typ().equals("WARN")).findFirst().orElseThrow();
        assertTrue(warnung.aktion().isEmpty());
        when(verstoesse.finden(ziel)).thenThrow(new IllegalStateException("Verstöße nicht lesbar"));
        assertFalse(anfrage(typ, "").erfolg());
    }

    @Test
    void katalogBeachtetDauergrenzenJeAktion() {
        when(config.dauerListe(anyString())).thenReturn(List.of("1h", "1d", "2d", "perm"));
        when(config.banMinMinuten()).thenReturn(1440L);
        when(config.banMaxMinuten()).thenReturn(1440L);
        when(config.muteMaxMinuten()).thenReturn(60L);
        when(config.timeoutMaxMinuten()).thenReturn(59L);
        when(config.freezeMaxMinuten()).thenReturn(1440L);
        assertAll(() -> assertEquals(List.of("1d"), dauern("ban")),
                () -> assertEquals(List.of("1h"), dauern("mute")),
                () -> assertEquals(List.of(), dauern("timeout")),
                () -> assertEquals(List.of("1h", "1d", "perm"), dauern("freeze")));
    }

    private List<String> dauern(String aktion) {
        var antwort = anfrage(Protokoll.GUI_KATALOG, aktion);
        assertTrue(antwort.erfolg());
        return antwort.eintraege().stream().filter(e -> e.typ().equals("DAUER"))
                .map(Protokoll.GuiZeile::titel).toList();
    }

    @Test
    void punkteBleibenVomAngebotBisZurAusfuehrungGleich() {
        var befehl = registriere("verstoss", de.lightrixx.punish.core.MessageKeys.VERSTOSS_ADD_ERFOLG);
        when(config.verstossStufenPunkte(de.lightrixx.punish.model.VerstossStufe.LOW)).thenReturn(5);
        var katalog = gebunden(Protokoll.GUI_KATALOG, "", "verstoss");
        assertTrue(katalog.eintraege().stream().anyMatch(e -> e.titel().equals("low") && e.details().equals("5")));
        String zeile = "verstoss add Spieler Grund level=low";
        assertFalse(gebunden(Protokoll.GUI_AKTION, "2", zeile).erfolg());
        assertTrue(gebunden(Protokoll.GUI_AKTION, "5", zeile).erfolg());
        verify(befehl).ausfuehren(any(), any());
    }
    @Test
    void guiRechtAlleinGibtKeinenZugriffAufFaelleOderPrueftexte() {
        assertFalse(anfrage(Protokoll.GUI_FAELLE, "").erfolg());
        assertFalse(anfrage(Protokoll.GUI_PRUEFUNG, "").erfolg());
        verifyNoInteractions(moderation);
    }

    @Test
    void hashOnlyVerbirgtAuchBereitsVorhandenenKlartextInDerGui() {
        rechte.add("punish.chatfilter.pruefung");
        when(config.chatfilterKlartextUbertragen()).thenReturn(false);
        when(moderation.pruefungen(ziel)).thenReturn(List.of(new ModerationsDienst.Pruefung(1, ziel, "Spieler", 1,
                "CHAT", "KI", .9, "ein-hash", "Alter Klartext", false, ModerationsDienst.PruefStatus.OFFEN, "", List.of())));
        var antwort = anfrage(Protokoll.GUI_PRUEFUNG, "");
        assertTrue(antwort.erfolg());
        assertFalse(antwort.eintraege().getFirst().details().contains("Alter Klartext"));
        assertTrue(antwort.eintraege().getFirst().details().contains("ein-hash"));
    }

    @Test
    void katalogGuiBietetOhneStrafrechtKeinenAusfuehrbarenVorschlag() {
        rechte.add("punish.katalog");
        when(config.moderationsAbschnitt("strafkatalog")).thenReturn(Map.of("regeln", Map.of("spam",
                Map.of("stufen", List.of(Map.of("befehl", "warn"))))));
        var antwort = anfrage(Protokoll.GUI_STRAFKATALOG, "");
        assertTrue(antwort.erfolg());
        assertEquals("", antwort.eintraege().getFirst().aktion());
        rechte.add("punish.warn");
        assertEquals("punish-katalog Spieler spam --global", anfrage(Protokoll.GUI_STRAFKATALOG, "").eintraege().getFirst().aktion());
    }
}

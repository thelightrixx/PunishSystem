package de.lightrixx.punish.command;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.NoteRecord;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.NoteService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.WarnService;
import de.lightrixx.punish.storage.PlayerCache;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ListenVorschauSchutzTest {

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "1"})
    void verstossTabVerratetKeineGeschuetztenKennungen(String nummer) {
        var uuid = UUID.randomUUID();
        var cache = mock(PlayerCache.class);
        when(cache.findenNachName("Ziel")).thenReturn(Optional.of(new CachedPlayer(uuid, "Ziel", "203.0.113.1", 1000)));
        when(cache.istFrischeNamensZuordnung("Ziel")).thenReturn(true);
        var schutz = mock(ProtectionService.class);
        when(schutz.istGeschuetzt(uuid, ProtectionService.IgnoreTyp.VERSTOSS)).thenReturn(true);
        var verstoesse = mock(de.lightrixx.punish.service.VerstossService.class);
        when(verstoesse.findeVerstoesse(uuid)).thenReturn(List.of(new VerstossRecord(1, "Ziel", "Intern", "Mod", 1000)));
        var befehl = new VerstossCommand(mock(MessageService.class), mock(Konfiguration.class), schutz, cache,
                verstoesse, mock(AuftragsPlaner.class), mock(SpielerVerzeichnis.class));
        String[] args = nummer.isEmpty() ? new String[]{"remove", "Ziel", ""}
                : new String[]{"remove", "Ziel", nummer, ""};

        org.junit.jupiter.api.Assertions.assertTrue(befehl.vervollstaendigen(mock(BefehlsSender.class), args).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"warn,true,false,true", "warn,false,true,true", "note,true,false,true", "note,false,true,true",
            "warn,false,false,true", "note,false,false,true", "warn,false,true,false", "note,false,true,false"})
    void loeschVorschauBeachtetDenGleichenSchutzWieDieListe(String typ, boolean geschuetzt, boolean fehler,
                                                          boolean failClosed) {
        var uuid = UUID.randomUUID();
        var cache = mock(PlayerCache.class);
        when(cache.findenNachName("Ziel")).thenReturn(Optional.of(new CachedPlayer(uuid, "Ziel", "203.0.113.1", 1000)));
        when(cache.istFrischeNamensZuordnung("Ziel")).thenReturn(true);
        var schutz = mock(ProtectionService.class);
        when(schutz.istFailClosed()).thenReturn(failClosed);
        if (fehler) {
            when(schutz.istGeschuetzt(eq(uuid), any())).thenThrow(new IllegalStateException("Nicht verfügbar"));
        } else {
            when(schutz.istGeschuetzt(eq(uuid), any())).thenReturn(geschuetzt);
        }
        var nachrichten = mock(MessageService.class);
        when(nachrichten.komponente(anyString(), anyMap())).thenReturn(Component.text("Liste"));
        when(nachrichten.komponenteOhnePraefix(anyString(), anyMap())).thenReturn(Component.text("Vertraulicher Inhalt"));
        var verzeichnis = mock(SpielerVerzeichnis.class);
        var config = mock(Konfiguration.class);
        var sender = mock(BefehlsSender.class);
        when(sender.hatRecht(anyString())).thenReturn(true);
        PunishCommand befehl;
        if (typ.equals("warn")) {
            var service = mock(WarnService.class);
            when(service.findeWarns(uuid)).thenReturn(List.of(new WarnRecord(1, "Ziel", "Intern", "Mod", 1000)));
            befehl = new WarnCommand(nachrichten, config, schutz, cache, service, mock(AuftragsPlaner.class), verzeichnis);
        } else {
            var service = mock(NoteService.class);
            when(service.findeNotizen(uuid)).thenReturn(List.of(new NoteRecord(1, "Ziel", "Intern", "Mod", 1000)));
            befehl = new PunishNoteCommand(nachrichten, config, schutz, cache, service, verzeichnis);
        }

        befehl.ausfuehren(sender, new String[]{"delete", "Ziel"});

        verify(nachrichten, geschuetzt || (fehler && failClosed) ? never() : times(1)).sendeBlock(eq(sender), anyList());
    }
}

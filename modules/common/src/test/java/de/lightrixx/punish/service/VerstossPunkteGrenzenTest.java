package de.lightrixx.punish.service;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.storage.LogWriter;
import de.lightrixx.punish.storage.VerstossRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VerstossPunkteGrenzenTest {
    private final UUID uuid = UUID.randomUUID();
    private final VerstossRepository repository = mock(VerstossRepository.class);
    private final BanService banns = mock(BanService.class);
    private final AutoBannService autoBanns = mock(AutoBannService.class);
    private final Konfiguration config = mock(Konfiguration.class);
    private final VerstossService dienst = new VerstossService(repository, banns, autoBanns, config,
            mock(HistoryService.class), mock(BroadcastService.class), mock(LogWriter.class),
            mock(MessageService.class), mock(AuftragsPlaner.class), mock(ProtectionService.class),
            mock(SpielerVerzeichnis.class));

    @Test
    void hohePunktsummeLoestAutoBannAusStattBeimUeberlaufZuKleinZuWerden() {
        when(config.limitSnapshot()).thenReturn(new Konfiguration.LimitSnapshot(2_000_000_000, "7d"));
        when(config.verstossStufenPunkte(any())).thenReturn(1_500_000_000);
        when(repository.finden(uuid)).thenReturn(List.of(
                new VerstossRecord(1, "Ziel", "Alt", "Mod", 1L, VerstossStufe.standard()),
                new VerstossRecord(2, "Ziel", "Neu", "Mod", 2L, VerstossStufe.standard())));

        dienst.autoBannErneutPruefen(uuid, "Ziel", "System");

        verify(autoBanns).autoBann(uuid, "Ziel", "System", Integer.MAX_VALUE, 2_000_000_000, false);
    }

    @Test
    void unlesbarerZaehlerNachDemSpeichernNutztGesattigtenVorherStand() {
        when(config.limitSnapshot()).thenReturn(new Konfiguration.LimitSnapshot(2_000_000_000, "7d"));
        when(config.verstossStufenPunkte(any())).thenReturn(1_500_000_000);
        var alt = new VerstossRecord(1, "Ziel", "Alt", "Mod", 1L, VerstossStufe.standard());
        when(repository.finden(uuid)).thenReturn(List.of(alt))
                .thenThrow(new IllegalStateException("Punkte nicht lesbar"));
        when(repository.anzahl(uuid)).thenThrow(new IllegalStateException("Anzahl nicht lesbar"));
        when(repository.hinzufuegen(any(), anyString(), anyString(), anyString(), any()))
                .thenReturn(new VerstossRecord(2, "Ziel", "Neu", "Mod", 2L, VerstossStufe.standard()));

        dienst.hinzufuegen(uuid, "Ziel", "Neu", "Mod", VerstossStufe.standard());

        verify(autoBanns).autoBann(uuid, "Ziel", "Mod", Integer.MAX_VALUE, 2_000_000_000, false);
    }

    @Test
    void unlesbarerZaehlerDarfBestehendenAutoBannNachVerstossEntfernungNichtAufheben() {
        when(config.limitSnapshot()).thenReturn(new Konfiguration.LimitSnapshot(6, "7d"));
        when(repository.entfernen(uuid, 1)).thenReturn(Optional.of(
                new VerstossRecord(1, "Ziel", "Grund", "Mod", 1L, VerstossStufe.standard())));
        when(repository.anzahl(uuid)).thenThrow(new IllegalStateException("Zähler nicht lesbar"));
        long jetzt = System.currentTimeMillis();
        when(banns.finden(eq(uuid), any())).thenReturn(Optional.of(
                new BanRecord(uuid, "Ziel", "Auto", "System", jetzt, jetzt + 600_000L, true)));

        assertTrue(dienst.entfernen(uuid, "Ziel", 1, "Mod"));

        verify(autoBanns, never()).autoPardonAufheben(any(), anyString(), anyString(), anyBoolean());
    }
}

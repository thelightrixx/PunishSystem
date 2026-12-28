package de.lightrixx.punish.bridge;

import de.lightrixx.punish.core.BukkitAuftragsPlaner;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BukkitAuftragsPlanerTest {
    @Test
    void einzelnerAbbruchGibtDenAuftragFrei() {
        var scheduler = mock(BukkitScheduler.class);
        var task = mock(BukkitTask.class);
        when(scheduler.runTask(any(Plugin.class), any(Runnable.class))).thenReturn(task);
        when(scheduler.isQueued(anyInt())).thenReturn(true);
        var planer = new BukkitAuftragsPlaner(mock(Plugin.class), scheduler);

        planer.aufgabe(() -> { }).abbrechen();

        assertEquals(0, planer.anzahlAktiv());
        planer.alleAbbrechen();
        verify(task, times(1)).cancel();
    }

    @Test
    void shutdownZwischenRegistrierungspruefungUndEinreihenStopptAuftrag() throws Exception {
        var scheduler = mock(BukkitScheduler.class);
        var task = mock(BukkitTask.class);
        when(scheduler.runTask(any(Plugin.class), any(Runnable.class))).thenReturn(task);
        when(scheduler.isQueued(anyInt())).thenReturn(true);
        var planer = new BukkitAuftragsPlaner(mock(Plugin.class), scheduler);
        var feld = BukkitAuftragsPlaner.class.getDeclaredField("aktiveTasks");
        feld.setAccessible(true);
        feld.set(planer, new java.util.HashSet<BukkitTask>() {
            @Override public boolean add(BukkitTask auftrag) {
                planer.alleAbbrechen();
                return super.add(auftrag);
            }
        });

        planer.aufgabe(() -> { });

        verify(task).cancel();
        assertEquals(0, planer.anzahlAktiv());
    }
}

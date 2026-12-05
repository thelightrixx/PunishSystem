package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VelocityAuftragsPlanerTest {
    @Test
    void einzelnerAbbruchGibtDenAuftragFrei() {
        var proxy = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        var task = mock(ScheduledTask.class);
        when(proxy.getScheduler().buildTask(any(), any(Runnable.class)).schedule()).thenReturn(task);
        var planer = new VelocityAuftragsPlaner(proxy, new Object());

        planer.aufgabe(() -> { }).abbrechen();
        planer.alleAbbrechen();

        verify(task, times(1)).cancel();
    }

    @Test
    void shutdownZwischenRegistrierungspruefungUndEinreihenStopptAuftrag() throws Exception {
        var proxy = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        var task = mock(ScheduledTask.class);
        when(proxy.getScheduler().buildTask(any(), any(Runnable.class)).schedule()).thenReturn(task);
        var planer = new VelocityAuftragsPlaner(proxy, new Object());
        var feld = VelocityAuftragsPlaner.class.getDeclaredField("aktiveTasks");
        feld.setAccessible(true);
        feld.set(planer, new java.util.HashSet<ScheduledTask>() {
            @Override public boolean add(ScheduledTask auftrag) {
                planer.alleAbbrechen();
                return super.add(auftrag);
            }
        });

        planer.aufgabe(() -> { });

        verify(task).cancel();
    }
}

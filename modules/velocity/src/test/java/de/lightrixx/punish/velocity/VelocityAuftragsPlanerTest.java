package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class VelocityAuftragsPlanerTest {
    @Test
    void shutdownWartetAufAktiveArbeitUndIgnoriertSpaeteCallbacks() throws Exception {
        var proxy = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        var task = mock(ScheduledTask.class);
        var callback = new java.util.concurrent.atomic.AtomicReference<Runnable>();
        var gestartet = new java.util.concurrent.CountDownLatch(1);
        var freigabe = new java.util.concurrent.CountDownLatch(1);
        var abbruch = new java.util.concurrent.CountDownLatch(1);
        doAnswer(aufruf -> { abbruch.countDown(); return null; }).when(task).cancel();
        var builder = mock(com.velocitypowered.api.scheduler.Scheduler.TaskBuilder.class);
        when(builder.schedule()).thenReturn(task);
        when(proxy.getScheduler().buildTask(any(), any(Runnable.class))).thenAnswer(aufruf -> {
            callback.set(aufruf.getArgument(1));
            return builder;
        });
        var planer = new VelocityAuftragsPlaner(proxy, new Object());
        var aufrufe = new java.util.concurrent.atomic.AtomicInteger();
        var freigegeben = new java.util.concurrent.atomic.AtomicBoolean();
        planer.aufgabe(() -> {
            aufrufe.incrementAndGet();
            gestartet.countDown();
            try {
                freigegeben.set(freigabe.await(5, java.util.concurrent.TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var arbeit = pool.submit(callback.get());
            org.junit.jupiter.api.Assertions.assertTrue(gestartet.await(2, java.util.concurrent.TimeUnit.SECONDS));
            var ende = pool.submit(planer::alleAbbrechen);
            try {
                org.junit.jupiter.api.Assertions.assertTrue(abbruch.await(2, java.util.concurrent.TimeUnit.SECONDS));
                org.junit.jupiter.api.Assertions.assertFalse(ende.isDone());
            } finally { freigabe.countDown(); }
            arbeit.get();
            ende.get();
            org.junit.jupiter.api.Assertions.assertTrue(freigegeben.get(), "Freigabe des laufenden Auftrags fehlt");
            callback.get().run();
            planer.alleAbbrechen();
            org.junit.jupiter.api.Assertions.assertEquals(1, aufrufe.get());
        }
    }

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

package de.lightrixx.punish.bridge;

import org.bukkit.plugin.Plugin;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

final class KanalVersand {
    private KanalVersand() {
    }

    static boolean aufServerthread(Plugin plugin, long fristMillis, BooleanSupplier versand) {
        var offen = new AtomicBoolean(true);
        var ergebnis = new CompletableFuture<Boolean>();
        var auftrag = plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!offen.compareAndSet(true, false)) {
                return;
            }
            try {
                ergebnis.complete(versand.getAsBoolean());
            } catch (RuntimeException | Error fehler) {
                ergebnis.completeExceptionally(fehler);
            }
        });
        try {
            return ergebnis.get(fristMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            // cancel() allein reicht nicht aus, wenn der Scheduler den Auftrag bereits entnommen hat.
            if (offen.compareAndSet(true, false)) {
                if (auftrag != null) {
                    auftrag.cancel();
                }
                throw new IllegalStateException("Kanal-Versand vor dem Start abgebrochen.", e);
            }
            throw new IllegalStateException("Kanal-Versand bereits gestartet, Zustellung ungewiss.", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException fehler) { throw fehler; }
            if (e.getCause() instanceof Error fehler) { throw fehler; }
            throw new IllegalStateException("Kanal-Versand fehlgeschlagen.", e.getCause());
        }
    }
}

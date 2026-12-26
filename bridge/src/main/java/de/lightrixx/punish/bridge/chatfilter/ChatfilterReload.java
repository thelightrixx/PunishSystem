package de.lightrixx.punish.bridge.chatfilter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.function.Consumer;

/** Fasst Anforderungen während eines geplanten oder laufenden Reloads zusammen. */
public final class ChatfilterReload {

    private static final Logger LOG = LoggerFactory.getLogger(ChatfilterReload.class);

    private final Consumer<Runnable> planer;
    private final Runnable laden;
    private boolean geplant;
    private boolean ausstehend;
    private boolean geschlossen;

    public ChatfilterReload(Consumer<Runnable> planer, Runnable laden) {
        this.planer = Objects.requireNonNull(planer);
        this.laden = Objects.requireNonNull(laden);
    }

    public void anfordern() {
        synchronized (this) {
            if (geschlossen) {
                return;
            }
            ausstehend = true;
            if (geplant) {
                return;
            }
            geplant = true;
        }
        plane();
    }

    private void plane() {
        try {
            planer.accept(this::ausfuehren);
        } catch (RuntimeException e) {
            synchronized (this) {
                geplant = false;
            }
            LOG.warn("Chatfilter-Reload konnte nicht geplant werden.", e);
        }
    }

    private void ausfuehren() {
        synchronized (this) {
            if (geschlossen) {
                geplant = false;
                return;
            }
            ausstehend = false;
        }
        try {
            laden.run();
        } catch (RuntimeException e) {
            LOG.warn("Chatfilter-Reload fehlgeschlagen.", e);
        } finally {
            boolean nachholen;
            synchronized (this) {
                nachholen = ausstehend && !geschlossen;
                geplant = nachholen;
            }
            if (nachholen) {
                plane();
            }
        }
    }

    public synchronized void schliessen() {
        geschlossen = true;
        ausstehend = false;
    }
}

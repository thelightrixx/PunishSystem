package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.SpeicherTransaktion;
import net.kyori.adventure.text.Component;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Die Bedingung bleibt auch in der asynchronen Schutzfortsetzung erhalten. */
record RuecknahmeSender(BefehlsSender original, IoExecutor io, BooleanSupplier unveraendert,
                        Runnable beiAenderung) implements BefehlsSender {
    void ausfuehren(Runnable arbeit) {
        SpeicherTransaktion.ausfuehren(io, () -> {
            if (unveraendert.getAsBoolean()) { arbeit.run(); }
            else { beiAenderung.run(); }
            return null;
        });
    }
    @Override public void nachricht(Component nachricht) { original.nachricht(nachricht); }
    @Override public boolean hatRecht(String knoten) { return original.hatRecht(knoten); }
    @Override public boolean istSpieler() { return original.istSpieler(); }
    @Override public UUID spielerUuid() { return original.spielerUuid(); }
    @Override public String name() { return original.name(); }
    @Override public String herkunft() { return original.herkunft(); }
    @Override public String abstandsSchluessel() { return original.abstandsSchluessel(); }
}

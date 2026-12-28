package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;

import java.util.LinkedHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Eine einmalige Bestätigung bindet die angezeigte Auswahl an den Ausführer. */
final class BefehlsVorschauen {
    private static final long GUELTIG_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final int MAX_VORSCHAUEN = 256;
    private record Vorschau(Object auswahl, long seit) { }

    private final LinkedHashMap<Object, Vorschau> vorschauen = new LinkedHashMap<>();
    private final LongSupplier uhr;

    BefehlsVorschauen(LongSupplier uhr) {
        this.uhr = uhr;
    }

    boolean freigegeben(BefehlsSender sender, Object auswahl, boolean bestaetigt, boolean pflicht) {
        Object schluessel = sender.abstandsSchluessel();
        if (schluessel == null) {
            schluessel = sender;
        }
        synchronized (vorschauen) {
            long jetzt = uhr.getAsLong();
            vorschauen.values().removeIf(v -> jetzt - v.seit() >= GUELTIG_NANOS);
            Vorschau vorher = vorschauen.remove(schluessel);
            if (bestaetigt) {
                return vorher != null && vorher.auswahl().equals(auswahl);
            }
            if (!pflicht) {
                return true;
            }
            if (vorschauen.size() >= MAX_VORSCHAUEN) {
                vorschauen.pollFirstEntry();
            }
            vorschauen.put(schluessel, new Vorschau(auswahl, jetzt));
            return false;
        }
    }
}

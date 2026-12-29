package de.lightrixx.punish.update;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.GeplanteAufgabe;

/** Pro Instanz höchstens ein Zeitplan. Bei gleichbleibender Quelle verschiebt ein Reload keine Frist. */
public final class UpdateZeitplan {
    private GeplanteAufgabe aufgabe;
    private volatile Object generation = new Object();
    private String quelle;
    private long minuten;
    private boolean geschlossen;

    public synchronized boolean passt(String quelle, long minuten) {
        return quelle.equals(this.quelle) && minuten == this.minuten;
    }

    public synchronized void plane(AuftragsPlaner planer, String quelle, long minuten,
                                   boolean sofort, Runnable pruefung) {
        if (geschlossen || passt(quelle, minuten)) return;
        stoppe();
        Object stand = generation;
        long ticks = HangarUpdateService.ticksFuerIntervallMinuten(minuten);
        Runnable auftrag = () -> {
            if (stand == generation && !planer.istGeschlossen()) {
                pruefung.run();
            }
        };
        if (!quelle.isBlank()) {
            if (ticks > 0) {
                aufgabe = planer.intervallAsync(auftrag, sofort ? 20L : ticks, ticks);
            } else if (sofort) {
                aufgabe = planer.spaeterAsync(auftrag, 20L);
            }
        }
        this.quelle = quelle;
        this.minuten = minuten;
    }

    private void stoppe() {
        generation = new Object();
        quelle = null;
        if (aufgabe != null) {
            aufgabe.abbrechen();
            aufgabe = null;
        }
    }

    public synchronized void schliessen() {
        geschlossen = true;
        stoppe();
    }
}

package de.lightrixx.punish.bridge;

import org.bukkit.Location;
import org.bukkit.entity.Vehicle;

final class BridgePlattform {
    static final String VARIANTE = "bridge";

    private BridgePlattform() {
    }

    static void setzeFahrzeugZurueck(Vehicle fahrzeug, Location von) {
        fahrzeug.teleport(von);
    }
}

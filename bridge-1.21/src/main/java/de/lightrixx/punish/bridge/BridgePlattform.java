package de.lightrixx.punish.bridge;

import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.Location;
import org.bukkit.entity.Vehicle;

final class BridgePlattform {
    static final String VARIANTE = "bridge-1.21";

    private BridgePlattform() {
    }

    static void setzeFahrzeugZurueck(Vehicle fahrzeug, Location von) {
        fahrzeug.teleport(von, TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }
}

package de.lightrixx.punish.bridge;

import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class BridgePlattformTest {
    @Test
    void meldetPassendeUpdateVariante() {
        var client = new KanalClient(mock(Plugin.class), new MuteCache());
        assertEquals("bridge-1.21", client.variante());
    }

    @Test
    void freezeSetztBesetztesFahrzeugMitPassagierenZurueck() {
        var event = FixRegressionTest.bewegeEingefrorenesFahrzeug();
        var fahrzeug = event.getVehicle();
        var von = event.getFrom();
        verify(fahrzeug).teleport(von, TeleportFlag.EntityState.RETAIN_PASSENGERS);
        verify(fahrzeug, never()).teleport(von);
    }
}

package de.lightrixx.punish.velocity;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

final class KlickBefehl {
    private KlickBefehl() {
    }

    static String aus(Component nachricht) {
        var klick = nachricht.clickEvent();
        assertNotNull(klick, "Die Nachricht muss anklickbar sein");
        assertEquals(ClickEvent.Action.RUN_COMMAND, klick.action());
        return assertInstanceOf(ClickEvent.Payload.Text.class, klick.payload()).value();
    }
}

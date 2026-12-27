package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class BefehlsVorschauenTest {
    @Test
    void bestaetigungIstEinmaligUndNachExaktEinerMinuteUngueltig() {
        var uhr = new AtomicLong();
        var vorschauen = new BefehlsVorschauen(uhr::get);
        var team = mock(BefehlsSender.class);
        assertFalse(vorschauen.freigegeben(team, "Bann", false, true));
        uhr.set(TimeUnit.MINUTES.toNanos(1) - 1);
        assertTrue(vorschauen.freigegeben(team, "Bann", true, true));
        assertFalse(vorschauen.freigegeben(team, "Bann", true, true));
        assertFalse(vorschauen.freigegeben(team, "Bann", false, true));
        uhr.addAndGet(TimeUnit.MINUTES.toNanos(1));
        assertFalse(vorschauen.freigegeben(team, "Bann", true, true));
    }

    @Test
    void statusVerbirgtAuchUnbestimmteIpv6Adresse() {
        var team = mock(BefehlsSender.class);
        assertEquals(":…", PunishStatusCommand.maskeIp(team, "::"));
        assertEquals("2001:db8:…", PunishStatusCommand.maskeIp(team, "2001:db8::1"));
    }
}

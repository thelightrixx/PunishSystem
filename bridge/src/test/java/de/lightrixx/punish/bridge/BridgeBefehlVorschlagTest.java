package de.lightrixx.punish.bridge;

import de.lightrixx.punish.net.Protokoll;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BridgeBefehlVorschlagTest {

    private static CommandSender senderMitRecht(String recht) {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenAnswer(aufruf ->
                recht.equals(aufruf.getArgument(0)));
        return sender;
    }

    @Test
    void pardonFindetAktivenNamenHinterDemLimit() {
        long jetzt = System.currentTimeMillis();
        List<Protokoll.BanEintrag> eintraege = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            eintraege.add(new Protokoll.BanEintrag(UUID.randomUUID(), "Andere" + i, "Grund",
                    "Mod", jetzt, Long.MAX_VALUE, "global"));
        }
        eintraege.add(new Protokoll.BanEintrag(UUID.randomUUID(), "Ziel", "Grund",
                "Mod", jetzt, Long.MAX_VALUE, "global"));
        BanCache banns = mock(BanCache.class);
        when(banns.alle()).thenReturn(eintraege);

        var weiter = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "pardon",
                "punish.pardon", false, null);
        weiter.mitStrafCaches(banns, null, null, null);

        assertEquals(List.of("Ziel"), weiter.vorschlaege(senderMitRecht("punish.pardon"),
                new String[]{"Zi"}));
    }

    @Test
    void unmuteIpFindetAktiveIpHinterDemLimit() {
        long jetzt = System.currentTimeMillis();
        List<Protokoll.IpMuteEintrag> eintraege = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            eintraege.add(new Protokoll.IpMuteEintrag("10.0.0." + i, "Grund", "Mod",
                    jetzt, Long.MAX_VALUE, "global"));
        }
        eintraege.add(new Protokoll.IpMuteEintrag("192.168.1.77", "Grund", "Mod",
                jetzt, Long.MAX_VALUE, "global"));
        IpMuteCache ips = mock(IpMuteCache.class);
        when(ips.alle()).thenReturn(eintraege);

        var weiter = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "unmute-ip",
                "punish.unmuteip", false, null);
        weiter.mitStrafCaches(null, null, null, ips);

        assertEquals(List.of("192.168.1.77"), weiter.vorschlaege(
                senderMitRecht("punish.unmuteip"), new String[]{"192."}));
    }
}

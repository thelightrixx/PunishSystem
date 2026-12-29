package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.util.TabHinweis;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PunishEditRechtTest {

    private static PunishEditCommand befehl() {
        return new PunishEditCommand(
                mock(de.lightrixx.punish.service.MessageService.class),
                mock(de.lightrixx.punish.core.Konfiguration.class),
                mock(de.lightrixx.punish.service.ProtectionService.class),
                mock(de.lightrixx.punish.storage.PlayerCache.class),
                mock(de.lightrixx.punish.service.VerstossService.class),
                mock(de.lightrixx.punish.service.WarnService.class),
                mock(de.lightrixx.punish.service.NoteService.class),
                mock(de.lightrixx.punish.service.BanService.class),
                mock(de.lightrixx.punish.service.MuteService.class),
                mock(de.lightrixx.punish.service.TimeoutService.class),
                mock(de.lightrixx.punish.service.IpBanService.class),
                mock(de.lightrixx.punish.service.IpMuteService.class),
                mock(de.lightrixx.punish.service.IpTimeoutService.class),
                mock(de.lightrixx.punish.util.TimeParser.class),
                mock(de.lightrixx.punish.core.AuftragsPlaner.class),
                mock(de.lightrixx.punish.core.SpielerVerzeichnis.class));
    }

    private static BefehlsSender senderMit(Set<String> rechte) {
        BefehlsSender sender = mock(BefehlsSender.class);
        when(sender.hatRecht(anyString())).thenAnswer(inv -> rechte.contains(inv.getArgument(0, String.class)));
        return sender;
    }

    @Test
    void felderUndScopePassenZumEintragstyp() {
        var sender = senderMit(Set.of("punish.edit"));
        var edit = befehl();
        assertEquals(List.of(), edit.vervollstaendigen(sender, new String[]{"ban", "Alex", "level="}));
        assertEquals(List.of("--unbekannt"), edit.vervollstaendigen(sender, new String[]{"ban", "Alex", "--unb"}));
        assertEquals(List.of(), edit.vervollstaendigen(sender, new String[]{"warn", "Alex", "1", "--"}));
        assertTrue(edit.vervollstaendigen(sender, new String[]{"violation", "Alex", "1", "stufe="})
                .contains("stufe=medium"));
    }

    @Test
    void editRechtDarfAlleTypen() {
        var befehl = befehl();
        var sender = senderMit(Set.of(Permissions.PUNISH_EDIT.node()));
        assertTrue(befehl.hatRecht(sender, new String[]{"ban", "X"}));
        assertTrue(befehl.hatRecht(sender, new String[]{"warn", "X"}));
        assertTrue(befehl.hatRecht(sender, new String[]{"show", "mute", "X"}));
    }

    @Test
    void warnRechtNurWarnTyp() {
        var befehl = befehl();
        var sender = senderMit(Set.of(Permissions.PUNISH_WARN.node()));
        assertTrue(befehl.hatRecht(sender, new String[]{"warn", "X"}));
        assertFalse(befehl.hatRecht(sender, new String[]{"ban", "X"}));
        assertFalse(befehl.hatRecht(sender, new String[]{"mute", "X"}));
        assertFalse(befehl.hatRecht(sender, new String[]{"show", "ban", "X"}));
        assertTrue(befehl.hatRecht(sender, new String[]{"show", "warn", "X"}));
    }

    @Test
    void banRechtNurBanTyp() {
        var befehl = befehl();
        var sender = senderMit(Set.of(Permissions.PUNISH_BAN.node()));
        assertTrue(befehl.hatRecht(sender, new String[]{"ban", "X"}));
        assertFalse(befehl.hatRecht(sender, new String[]{"warn", "X"}));
    }

    @Test
    void ohneRechtKeinEdit() {
        var befehl = befehl();
        var sender = senderMit(Set.of());
        assertFalse(befehl.hatRecht(sender, new String[]{"warn", "X"}));
        assertFalse(befehl.hatRecht(sender, new String[]{"unbekannt", "X"}));
    }

    @Test
    void einzelnesVerstossEditRechtMachtDenBefehlSichtbar() {
        var befehl = befehl();
        var sender = senderMit(Set.of(Permissions.PUNISH_VERSTOSS_EDIT.node()));
        assertTrue(befehl.hatRecht(sender, new String[]{"verstoss", "Steve", "1", "grund=Spam"}));
        assertTrue(befehl.sichtbarFuer(sender));
        assertTrue(befehl.vervollstaendigen(sender, new String[]{""}).contains("verstoss"));
        assertFalse(befehl.hatRecht(sender, new String[]{"ban", "Steve"}));
    }

    @Test
    void nullSenderAbgelehnt() {
        assertFalse(befehl().hatRecht(null, new String[]{"ban", "X"}));
    }

    @Test
    void verstossStufenNachNummerUndGrund() {
        var befehl = befehl();
        var sender = senderMit(Set.of(Permissions.PUNISH_EDIT.node()));
        var stufen = List.of("level=low", "level=medium", "level=high");

        assertTrue(befehl.vervollstaendigen(sender, TabHinweis.teile("verstoss Steve 2 ")).containsAll(stufen));
        String basis = "verstoss Steve 2 grund=Spam im Chat ";
        assertTrue(befehl.vervollstaendigen(sender, TabHinweis.teile(basis)).containsAll(stufen));
        assertEquals(stufen, befehl.vervollstaendigen(sender, TabHinweis.teile(basis + "l")));
    }
}

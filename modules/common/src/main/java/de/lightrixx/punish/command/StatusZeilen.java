package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.model.BanRecord;
import de.lightrixx.punish.model.FreezeRecord;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.IpMuteRecord;
import de.lightrixx.punish.model.IpTimeoutRecord;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.model.TimeoutRecord;
import de.lightrixx.punish.model.VerstossKennung;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.util.ZeitFormat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

final class StatusZeilen {
    private final MessageService messageService;
    private final Supplier<List<String>> server;

    StatusZeilen(MessageService messageService, Supplier<List<String>> server) {
        this.messageService = messageService;
        this.server = server;
    }

    Component baueBannZeile(BefehlsSender sender, BanRecord bann, long jetzt) {
        String typ = (bann.autoBann() ? "Auto-Bann"
                : (bann.ablaufAm() == null ? "Permanenter Bann" : "Bann"))
                + " [" + bann.scope().anzeige() + "]";
        Map<String, String> ph = aktivPlatzhalter(typ, bann.spielerName(), bann.ausfuehrer(),
                bann.grund(), bann.erstelltAm(), bann.ablaufAm(), jetzt);
        ph.put("scope", bann.scope().anzeige());
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_PARDON.node()) && gueltigerName(bann.spielerName())) {
            return mitKlick(zeile, "/pardon " + bann.spielerName() + " " + bann.scope().alsFlag(), ph);
        }
        return zeile;
    }

    Component baueMuteZeile(BefehlsSender sender, MuteRecord mute, long jetzt) {
        Map<String, String> ph = aktivPlatzhalter("Mute [" + mute.scope().anzeige() + "]",
                mute.spielerName(), mute.ausfuehrer(),
                mute.grund(), mute.erstelltAm(), mute.ablaufAm(), jetzt);
        ph.put("scope", mute.scope().anzeige());
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_UNMUTE.node()) && gueltigerName(mute.spielerName())) {
            return mitKlick(zeile, "/unmute " + mute.spielerName() + " " + mute.scope().alsFlag(), ph);
        }
        return zeile;
    }

    Component baueTimeoutZeile(BefehlsSender sender, TimeoutRecord timeout, long jetzt) {
        Map<String, String> ph = aktivPlatzhalter("Timeout [" + timeout.scope().anzeige() + "]",
                timeout.spielerName(), timeout.ausfuehrer(),
                timeout.grund(), timeout.erstelltAm(), timeout.ablaufAm(), jetzt);
        ph.put("scope", timeout.scope().anzeige());
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_UNTIMEOUT.node()) && gueltigerName(timeout.spielerName())) {
            return mitKlick(zeile, "/untimeout " + timeout.spielerName() + " " + timeout.scope().alsFlag(), ph);
        }
        return zeile;
    }

    Component baueFreezeZeile(BefehlsSender sender, FreezeRecord freeze, long jetzt) {
        Long ablauf = freeze.istPermanent() ? null : freeze.ablaufAm();
        Map<String, String> ph = aktivPlatzhalter("Freeze [" + freeze.scope().anzeige() + "]",
                freeze.spielerName(), freeze.ausfuehrer(),
                freeze.grund(), freeze.erstelltAm(), ablauf, jetzt);
        ph.put("scope", freeze.scope().anzeige());
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_UNFREEZE.node()) && gueltigerName(freeze.spielerName())) {
            return mitKlick(zeile, "/unfreeze " + freeze.spielerName() + " " + freeze.scope().alsFlag(), ph);
        }
        return zeile;
    }

    static String maskeIp(BefehlsSender sender, String ip) {
        if (ip == null || ip.isBlank() || sender == null
                || sender.hatRecht(Permissions.PUNISH_ALTS.node())) {
            return ip;
        }
        String text = ip.trim();
        int doppelpunkt = text.indexOf(':');
        if (doppelpunkt >= 0) {
            String[] teile = text.split(":", -1);
            String kopf = teile.length > 1 && !teile[1].isBlank() ? teile[0] + ":" + teile[1] : teile[0];
            return kopf + ":…";
        }
        int ersterPunkt = text.indexOf('.');
        if (ersterPunkt < 0) {
            return "…";
        }
        int zweiterPunkt = text.indexOf('.', ersterPunkt + 1);
        return (zweiterPunkt < 0 ? text.substring(0, ersterPunkt) : text.substring(0, zweiterPunkt)) + ".…";
    }

    Component baueIpBannZeile(BefehlsSender sender, IpBanRecord ipBann) {
        long jetzt = System.currentTimeMillis();
        Map<String, String> ph = aktivPlatzhalter("IP-Bann [" + ipBann.scope().anzeige() + "]",
                maskeIp(sender, ipBann.ip()), ipBann.ausfuehrer(),
                ipBann.grund(), ipBann.erstelltAm(), ipBann.ablaufAm(), jetzt);
        ph.put("scope", ipBann.scope().anzeige());
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_ALTS.node())
                && sender.hatRecht(Permissions.PUNISH_UNBANIP.node())) {
            return mitKlick(zeile, "/unban-ip " + ipBann.ip() + " " + ipBann.scope().alsFlag(), ph);
        }
        return zeile;
    }

    Component baueIpMuteZeile(BefehlsSender sender, IpMuteRecord ipMute) {
        long jetzt = System.currentTimeMillis();
        Map<String, String> ph = aktivPlatzhalter("IP-Mute [" + ipMute.scope().anzeige() + "]",
                maskeIp(sender, ipMute.ip()), ipMute.ausfuehrer(),
                ipMute.grund(), ipMute.erstelltAm(), ipMute.ablaufAm(), jetzt);
        ph.put("scope", ipMute.scope().anzeige());
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_ALTS.node())
                && sender.hatRecht(Permissions.PUNISH_UNMUTEIP.node())) {
            return mitKlick(zeile, "/unmute-ip " + ipMute.ip() + " " + ipMute.scope().alsFlag(), ph);
        }
        return zeile;
    }

    Component baueIpTimeoutZeile(BefehlsSender sender, IpTimeoutRecord ipTimeout) {
        long jetzt = System.currentTimeMillis();
        Map<String, String> ph = aktivPlatzhalter("IP-Timeout [" + ipTimeout.scope().anzeige() + "]",
                maskeIp(sender, ipTimeout.ip()), ipTimeout.ausfuehrer(),
                ipTimeout.grund(), ipTimeout.erstelltAm(), ipTimeout.ablaufAm(), jetzt);
        ph.put("scope", ipTimeout.scope().anzeige());
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_ALTS.node())
                && sender.hatRecht(Permissions.PUNISH_UNTIMEOUTIP.node())) {
            return mitKlick(zeile, "/untimeout-ip " + ipTimeout.ip() + " " + ipTimeout.scope().alsFlag(), ph);
        }
        return zeile;
    }

    Component baueVerstossZeile(BefehlsSender sender, VerstossRecord verstoss, String spielerName) {
        Map<String, String> ph = new HashMap<>(Map.of(
                "id", String.valueOf(verstoss.nummer()),
                "spieler", spielerName,
                "grund", verstoss.grund(),
                "stufe", verstoss.stufe().schluessel(),
                "ausfuehrer", verstoss.ausfuehrer(),
                "datum", ZeitFormat.formatZeitpunkt(verstoss.erstelltAm())));

        ph.put("kennung", VerstossKennung.kennung(verstoss));
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_VERSTOSS_EINTRAG, ph);
        if ((sender.hatRecht(Permissions.PUNISH_VERSTOSS_REMOVE.node()) || sender.hatRecht(Permissions.PUNISH_VERSTOSS.node()))
                && gueltigerName(spielerName)) {
            return mitKlick(zeile, "/verstoss remove " + spielerName + " " + verstoss.nummer(), ph);
        }
        return zeile;
    }

    Component baueWarnZeile(BefehlsSender sender, WarnRecord warn, String spielerName) {
        Map<String, String> ph = new HashMap<>(Map.of(
                "id", String.valueOf(warn.nummer()),
                "spieler", spielerName,
                "grund", warn.grund(),
                "text", warn.grund(),
                "ausfuehrer", warn.ausfuehrer(),
                "datum", ZeitFormat.formatZeitpunkt(warn.erstelltAm())));
        Component zeile = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_WARN_EINTRAG, ph);
        if (sender.hatRecht(Permissions.PUNISH_WARN.node()) && gueltigerName(spielerName)) {
            return mitKlick(zeile, "/warn delete " + spielerName + " " + warn.nummer(), ph);
        }
        return zeile;
    }

    private Map<String, String> aktivPlatzhalter(String typ, String ziel, String ausfuehrer,
                                                 String grund, long erstelltAm, Long ablaufAm, long jetzt) {
        Map<String, String> ph = new HashMap<>();
        ph.put("typ", typ);
        ph.put("ziel", ziel);
        ph.put("ausfuehrer", ausfuehrer);
        ph.put("grund", ScopeParser.saeubereGrund(grund, server.get()));
        ph.put("datum", ZeitFormat.formatZeitpunkt(erstelltAm));
        ph.put("ablauf", ablaufAm != null ? ZeitFormat.formatZeitpunkt(ablaufAm) : "Permanent");
        ph.put("verbleibend", ablaufAm != null
                ? ZeitFormat.formatRestzeit(Math.max(0L, ablaufAm - jetzt))
                : "Permanent");
        return ph;
    }

    private Component mitKlick(Component zeile, String befehl, Map<String, String> ph) {
        Component hover = messageService.komponenteOhnePraefix(MessageKeys.PUNISH_STATUS_HOVER, ph);
        return zeile.hoverEvent(HoverEvent.showText(hover))
                .clickEvent(ClickEvent.suggestCommand(befehl));
    }

    private boolean gueltigerName(String name) {
        return name != null && name.matches("[A-Za-z0-9_]{3,16}");
    }
}

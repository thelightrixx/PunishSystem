package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.EditTypen;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.NoteRecord;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.WarnRecord;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import static de.lightrixx.punish.command.PunishCommand.LOG;
import static de.lightrixx.punish.command.PunishEditCommand.MODUS_SHOW;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_BAN;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_BAN_IP;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_MUTE;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_MUTE_IP;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_NOTE;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_TIMEOUT;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_TIMEOUT_IP;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_VERSTOSS;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_WARN;
import static de.lightrixx.punish.command.PunishEditCommand.hatTypRecht;
import static de.lightrixx.punish.command.PunishEditCommand.normalisiereTyp;

final class PunishEditVorschlaege {

    private static final List<String> TYPEN = List.of(
            TYP_VERSTOSS, TYP_WARN, TYP_NOTE,
            TYP_BAN, TYP_MUTE, TYP_TIMEOUT,
            TYP_BAN_IP, TYP_MUTE_IP, TYP_TIMEOUT_IP);

    private final PunishEditCommand befehl;
    private final PunishEditCommand.Dienste dienste;

    PunishEditVorschlaege(PunishEditCommand befehl, PunishEditCommand.Dienste dienste) {
        this.befehl = befehl;
        this.dienste = dienste;
    }

    private boolean darfTypSehen(BefehlsSender sender, String typ) {
        return sender != null
                && (sender.hatRecht(Permissions.PUNISH_EDIT.node()) || hatTypRecht(sender, typ));
    }

    private List<String> erlaubteTypen(BefehlsSender sender) {
        if (sender != null && sender.hatRecht(Permissions.PUNISH_EDIT.node())) {
            return new ArrayList<>(TYPEN);
        }
        List<String> erlaubte = new ArrayList<>();
        for (String typ : TYPEN) {
            if (darfTypSehen(sender, typ)) {
                erlaubte.add(typ);
            }
        }
        return erlaubte;
    }

    List<String> vervollstaendigen(BefehlsSender sender, String[] args) {
        if (args.length == 0) {
            return List.of();
        }
        String aktuell = Objects.requireNonNullElse(args[args.length - 1], "");
        if (args.length == 1) {
            List<String> alle = new ArrayList<>();
            alle.add(MODUS_SHOW);
            alle.addAll(erlaubteTypen(sender));
            return befehl.filtere(alle, args[0]);
        }
        boolean show = MODUS_SHOW.equalsIgnoreCase(args[0]);
        if (show && args.length == 2) {
            return befehl.filtere(erlaubteTypen(sender), aktuell);
        }
        String typ = normalisiereTyp(args[show ? 1 : 0]);
        if (typ == null || !darfTypSehen(sender, typ)) {
            return List.of();
        }
        boolean liste = EditTypen.istListenTyp(typ);
        if (aktuell.startsWith("--")) {
            return liste ? List.of() : befehl.scopeVorschlaegeMitUnbekannt(aktuell);
        }
        if (aktuell.startsWith("-")) {
            return show ? List.of() : befehl.silentVorschlag(sender, aktuell);
        }
        int ziel = show ? 2 : 1;
        if (args.length == ziel + 1) {
            return zielKandidaten(sender, typ, aktuell);
        }
        if (liste && args.length == ziel + 2) {
            return nummernVorschlaege(typ, args[ziel], aktuell);
        }
        if (show) {
            return List.of();
        }
        List<String> felder = EditTypen.felder(typ, aktuell,
                liste ? List.of() : befehl.dauerVorschlaegeOhnePermFuer(typ),
                sender.hatRecht(Permissions.PUNISH_PERMABANN.node()));
        if (!aktuell.contains("=")) {
            if (!TYP_NOTE.equals(typ) && (!TYP_VERSTOSS.equals(typ) || args.length == 4)) {
                felder.addAll(befehl.grundVorschlaege(typ));
            }
            if (!liste) {
                felder.addAll(befehl.scopeVorschlaegeMitUnbekannt("--"));
            }
            felder.addAll(befehl.silentVorschlag(sender, ""));
        }
        return befehl.filtere(felder, aktuell);
    }

    private List<String> zielKandidaten(BefehlsSender sender, String typ, String prefix) {
        List<String> alle = new ArrayList<>(befehl.bestrafbareSpielerNamen());
        alle.addAll(befehl.spielerNamenMitPrefix(prefix, 25));
        if (istIpTyp(typ) && sender != null && sender.hatRecht(Permissions.PUNISH_ALTS.node())) {
            alle.addAll(ipVorschlaege(prefix));
        }
        return befehl.filtere(alle, prefix).stream().distinct().limit(50).toList();
    }

    private List<String> ipVorschlaege(String prefix) {
        String vergleich = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        List<String> treffer = new ArrayList<>();
        try {
            for (var b : dienste.ipBanService().findeAktiveIpBannsFuerTab()) {
                if (b == null || b.ip() == null) {
                    continue;
                }
                if (vergleich.isEmpty() || b.ip().toLowerCase(Locale.ROOT).startsWith(vergleich)) {
                    treffer.add(b.ip());
                }
                if (treffer.size() >= 15) {
                    break;
                }
            }
        } catch (Exception e) {
            LOG.debug("IP-Bann-Tab-Scan übersprungen.", e);
        }
        try {
            for (var m : dienste.ipMuteService().findeAktiveMutesFuerTab()) {
                if (m == null || m.ip() == null) {
                    continue;
                }
                if (vergleich.isEmpty() || m.ip().toLowerCase(Locale.ROOT).startsWith(vergleich)) {
                    if (!treffer.contains(m.ip())) {
                        treffer.add(m.ip());
                    }
                }
                if (treffer.size() >= 25) {
                    break;
                }
            }
        } catch (Exception e) {
            LOG.debug("IP-Mute-Tab-Scan übersprungen.", e);
        }
        try {
            for (var t : dienste.ipTimeoutService().findeAktiveTimeoutsFuerTab()) {
                if (t == null || t.ip() == null) {
                    continue;
                }
                if (vergleich.isEmpty() || t.ip().toLowerCase(Locale.ROOT).startsWith(vergleich)) {
                    if (!treffer.contains(t.ip())) {
                        treffer.add(t.ip());
                    }
                }
                if (treffer.size() >= 35) {
                    break;
                }
            }
        } catch (Exception e) {
            LOG.debug("IP-Timeout-Tab-Scan übersprungen.", e);
        }
        return treffer;
    }

    private List<String> nummernVorschlaege(String typ, String spielerName, String aktuell) {
        Optional<CachedPlayer> ziel = befehl.zielAufloesen(spielerName);
        if (ziel.isEmpty()) {
            return List.of();
        }
        try {
            if (TYP_VERSTOSS.equals(typ)) {
                List<VerstossRecord> alle = dienste.verstossService().findeVerstoesse(ziel.get().uuid());
                if (alle == null || alle.isEmpty()) {
                    return List.of();
                }
                return befehl.filtere(alle.stream().filter(Objects::nonNull)
                        .sorted(Comparator.comparingInt(VerstossRecord::nummer).reversed())
                        .map(v -> String.valueOf(v.nummer())).toList(), aktuell).stream().limit(10).toList();
            }
            if (TYP_WARN.equals(typ)) {
                List<WarnRecord> alle = dienste.warnService().findeWarns(ziel.get().uuid());
                if (alle == null || alle.isEmpty()) {
                    return List.of();
                }
                return befehl.filtere(alle.stream().filter(Objects::nonNull)
                        .sorted(Comparator.comparingInt(WarnRecord::nummer).reversed())
                        .map(w -> String.valueOf(w.nummer())).toList(), aktuell).stream().limit(10).toList();
            }
            if (TYP_NOTE.equals(typ)) {
                List<NoteRecord> alle = dienste.noteService().findeNotizen(ziel.get().uuid());
                if (alle == null || alle.isEmpty()) {
                    return List.of();
                }
                return befehl.filtere(alle.stream().filter(Objects::nonNull)
                        .sorted(Comparator.comparingInt(NoteRecord::nummer).reversed())
                        .map(n -> String.valueOf(n.nummer())).toList(), aktuell).stream().limit(10).toList();
            }
        } catch (Exception e) {
            LOG.debug("Edit-Nummern-Vorschau für '{}' fehlgeschlagen.", typ, e);
            return List.of();
        }
        return List.of();
    }

    private static boolean istIpTyp(String typ) {
        return TYP_BAN_IP.equals(typ) || TYP_MUTE_IP.equals(typ) || TYP_TIMEOUT_IP.equals(typ);
    }
}

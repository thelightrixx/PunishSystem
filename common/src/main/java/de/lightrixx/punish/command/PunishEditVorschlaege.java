package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.NoteRecord;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.util.TabHinweis;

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
        String letztes = args[args.length - 1];
        if (letztes != null && letztes.startsWith("--")) {
            return befehl.scopeVorschlaege(letztes);
        }
        if (letztes != null && letztes.startsWith("-")) {
            return befehl.silentVorschlag(sender, letztes);
        }
        if (args.length == 1) {
            List<String> alle = new ArrayList<>();
            alle.add(MODUS_SHOW);
            alle.addAll(erlaubteTypen(sender));
            return befehl.filtere(alle, args[0]);
        }
        boolean show = MODUS_SHOW.equalsIgnoreCase(args[0]);
        if (show) {
            if (args.length == 2) {
                return befehl.filtere(erlaubteTypen(sender), args[1]);
            }
            String typ = normalisiereTyp(args[1]);
            if (typ == null) {
                return List.of();
            }
            if (!darfTypSehen(sender, typ)) {
                return List.of();
            }
            if (args.length == 3) {
                return befehl.filtere(zielKandidaten(sender, typ, args[2]), args[2]);
            }
            if (args.length == 4 && istListenTyp(typ)) {
                return befehl.filtere(nummernVorschlaege(typ, args[2], args[3]), args[3]);
            }
            return List.of();
        }
        String typ = normalisiereTyp(args[0]);
        if (typ == null) {
            return List.of();
        }
        if (!darfTypSehen(sender, typ)) {
            return List.of();
        }
        if (args.length == 2) {
            return befehl.filtere(zielKandidaten(sender, typ, args[1]), args[1]);
        }
        if (args.length == 3 && istListenTyp(typ)) {
            return befehl.filtere(nummernVorschlaege(typ, args[1], args[2]), args[2]);
        }
        String aktuell = args[args.length - 1];
        if (aktuell != null && aktuell.contains("=")) {
            String key = aktuell.substring(0, aktuell.indexOf('=')).toLowerCase(Locale.ROOT);
            if (key.equals("level") || key.equals("stufe")) {
                return befehl.filtere(TabHinweis.VERSTOSS_LEVEL_VORSCHLAEGE, aktuell);
            }
            if (key.equals("dauer") || key.equals("duration") || key.equals("zeit")) {
                List<String> vorschlaege = new ArrayList<>();
                for (String d : befehl.dauerVorschlaegeOhnePermFuer(typ)) {
                    vorschlaege.add("dauer=" + d);
                }
                if (TYP_BAN_IP.equals(typ)
                        && sender != null && sender.hatRecht(Permissions.PUNISH_PERMABANN.node())) {
                    vorschlaege.add("dauer=perm");
                }
                return befehl.filtere(vorschlaege, aktuell);
            }
        }
        if (TYP_VERSTOSS.equals(typ)) {
            List<String> felder = new ArrayList<>(TabHinweis.VERSTOSS_LEVEL_VORSCHLAEGE);
            felder.add("grund=");
            if (args.length == 4) {
                felder.addAll(befehl.grundVorschlaege(typ));
            }
            felder.addAll(befehl.silentVorschlag(sender, ""));
            return befehl.filtere(felder, aktuell);
        }
        List<String> gemischt = new ArrayList<>();
        if (istAktivTyp(typ) || istIpTyp(typ)) {
            for (String d : befehl.dauerVorschlaegeOhnePermFuer(typ)) {
                gemischt.add("dauer=" + d);
            }
            gemischt.add("grund=");
        } else if (TYP_NOTE.equals(typ)) {
            gemischt.add("text=");
        } else {
            gemischt.add("grund=");
        }
        gemischt.addAll(befehl.grundVorschlaege(typ));
        gemischt.addAll(befehl.scopeVorschlaege("--"));
        gemischt.addAll(befehl.silentVorschlag(sender, ""));
        return befehl.filtere(gemischt, aktuell);
    }

    private List<String> zielKandidaten(BefehlsSender sender, String typ, String prefix) {
        if (istIpTyp(typ)) {
            List<String> alle = new ArrayList<>(befehl.bestrafbareSpielerNamen());
            alle.addAll(befehl.spielerNamenMitPrefix(prefix, 25));
            if (sender != null && sender.hatRecht(Permissions.PUNISH_ALTS.node())) {
                try {
                    alle.addAll(ipVorschlaege(prefix));
                } catch (Exception e) {
                    LOG.debug("IP-Tab-Complete übersprungen.", e);
                }
            }
            return alle.stream().distinct().limit(50).toList();
        }
        List<String> alle = new ArrayList<>(befehl.bestrafbareSpielerNamen());
        alle.addAll(befehl.spielerNamenMitPrefix(prefix, 25));
        return alle.stream().distinct().limit(50).toList();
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
                        .limit(10).map(v -> String.valueOf(v.nummer())).toList(), aktuell);
            }
            if (TYP_WARN.equals(typ)) {
                List<WarnRecord> alle = dienste.warnService().findeWarns(ziel.get().uuid());
                if (alle == null || alle.isEmpty()) {
                    return List.of();
                }
                return befehl.filtere(alle.stream().filter(Objects::nonNull)
                        .sorted(Comparator.comparingInt(WarnRecord::nummer).reversed())
                        .limit(10).map(w -> String.valueOf(w.nummer())).toList(), aktuell);
            }
            if (TYP_NOTE.equals(typ)) {
                List<NoteRecord> alle = dienste.noteService().findeNotizen(ziel.get().uuid());
                if (alle == null || alle.isEmpty()) {
                    return List.of();
                }
                return befehl.filtere(alle.stream().filter(Objects::nonNull)
                        .sorted(Comparator.comparingInt(NoteRecord::nummer).reversed())
                        .limit(10).map(n -> String.valueOf(n.nummer())).toList(), aktuell);
            }
        } catch (Exception e) {
            LOG.debug("Edit-Nummern-Vorschau für '{}' fehlgeschlagen.", typ, e);
            return List.of();
        }
        return List.of();
    }

    private static boolean istListenTyp(String typ) {
        return TYP_VERSTOSS.equals(typ) || TYP_WARN.equals(typ) || TYP_NOTE.equals(typ);
    }

    private static boolean istAktivTyp(String typ) {
        return TYP_BAN.equals(typ) || TYP_MUTE.equals(typ) || TYP_TIMEOUT.equals(typ);
    }

    private static boolean istIpTyp(String typ) {
        return TYP_BAN_IP.equals(typ) || TYP_MUTE_IP.equals(typ) || TYP_TIMEOUT_IP.equals(typ);
    }
}

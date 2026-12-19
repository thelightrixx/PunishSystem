package de.lightrixx.punish.command;

import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.NoteRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.VerstossKennung;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.util.MiniMessageUtil;
import de.lightrixx.punish.util.ZeitFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static de.lightrixx.punish.command.PunishCommand.LOG;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_BAN;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_BAN_IP;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_MUTE;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_MUTE_IP;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_NOTE;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_TIMEOUT;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_TIMEOUT_IP;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_VERSTOSS;
import static de.lightrixx.punish.command.PunishEditCommand.TYP_WARN;
import static de.lightrixx.punish.command.PunishEditCommand.normalisiereTyp;

final class PunishEditAnzeige {

    private final PunishEditCommand befehl;
    private final MessageService messageService;
    private final PunishEditCommand.Dienste dienste;
    private final PunishEditEingaben eingaben;

    PunishEditAnzeige(PunishEditCommand befehl, PunishEditCommand.Dienste dienste, PunishEditEingaben eingaben) {
        this.befehl = befehl;
        this.messageService = befehl.messageService;
        this.dienste = dienste;
        this.eingaben = eingaben;
    }

    void anzeigen(BefehlsSender sender, String[] args, ServerScope scope) {
        if (args.length < 2) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        String typ = normalisiereTyp(args[0]);
        if (typ == null) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        switch (typ) {
            case TYP_VERSTOSS -> zeigeVerstoss(sender, args[1], args.length >= 3 ? args[2] : null);
            case TYP_WARN -> zeigeWarn(sender, args[1], args.length >= 3 ? args[2] : null);
            case TYP_NOTE -> zeigeNotiz(sender, args[1], args.length >= 3 ? args[2] : null);
            case TYP_BAN -> zeigeBan(sender, args[1], scope);
            case TYP_MUTE -> zeigeMute(sender, args[1], scope);
            case TYP_TIMEOUT -> zeigeTimeout(sender, args[1], scope);
            case TYP_BAN_IP -> zeigeBanIp(sender, args[1], scope);
            case TYP_MUTE_IP -> zeigeMuteIp(sender, args[1], scope);
            case TYP_TIMEOUT_IP -> zeigeTimeoutIp(sender, args[1], scope);
            default -> messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
        }
    }

    private void zeigeVerstoss(BefehlsSender sender, String zielName, String nummerRoh) {
        Optional<CachedPlayer> ziel = befehl.zielAufloesen(zielName);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", zielName));
            return;
        }
        CachedPlayer spieler = ziel.get();
        befehl.sendeSchutzHinweis(sender, spieler.name(), befehl.schutzErgebnis(spieler.uuid()));
        List<VerstossRecord> alle;
        try {
            alle = dienste.verstossService().findeVerstoesse(spieler.uuid());
        } catch (Exception e) {
            LOG.warn("Punish-Edit-Show Verstöße für {} fehlgeschlagen.", spieler.uuid(), e);
            return;
        }
        if (alle == null || alle.isEmpty()) {
            messageService.senden(sender, MessageKeys.VERSTOESSE_LEER, Map.of("spieler", spieler.name()));
            return;
        }
        var mini = MiniMessageUtil.miniMessage();
        List<Component> zeilen = new ArrayList<>();
        if (nummerRoh != null && !nummerRoh.isBlank()) {
            Optional<Integer> nummer = eingaben.parseNummer(nummerRoh);
            if (nummer.isEmpty()) {
                messageService.senden(sender, MessageKeys.NUMMER_UNGUELTIG, Map.of("nummer", nummerRoh));
                return;
            }
            VerstossRecord treffer = null;
            for (VerstossRecord v : alle) {
                if (v != null && v.nummer() == nummer.get()) {
                    treffer = v;
                    break;
                }
            }
            if (treffer == null) {
                messageService.senden(sender, MessageKeys.VERSTOSS_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            zeilen.add(messageService.mitPraefix(mini.deserialize("<yellow>Verstoß <white>#" + treffer.nummer()
                    + "<yellow> von <white>" + mini.escapeTags(spieler.name()))));
            zeilen.add(mini.deserialize("<gray>Stufe: <white>" + mini.escapeTags(treffer.stufe().schluessel())
                    + " <gray>Grund: <white>" + mini.escapeTags(treffer.grund())));
            zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(treffer.ausfuehrer())
                    + " <gray>am <white>" + mini.escapeTags(ZeitFormat.formatZeitpunkt(treffer.erstelltAm()))
                    + " <gray>(Datum/Ausführer sind gesperrt)"));
            String basis = "/punish-edit verstoss " + spieler.name() + " " + treffer.nummer() + " ";
            zeilen.add(mini.deserialize("<gray>Klick: ")
                    .append(mini.deserialize("<green>[Grund ändern]")
                            .clickEvent(ClickEvent.suggestCommand(basis + "grund="))
                            .hoverEvent(HoverEvent.showText(
                                    mini.deserialize("<gray>Grund ändern"))))
                    .append(mini.deserialize(" <yellow>[Level ändern]")
                            .clickEvent(ClickEvent.suggestCommand(basis + "level="))
                            .hoverEvent(HoverEvent.showText(
                                    mini.deserialize("<gray>Level ändern")))));
            messageService.sendeBlock(sender, zeilen);
            return;
        }
        zeilen.add(messageService.mitPraefix(
                mini.deserialize("<gray>Verstöße von <white>" + mini.escapeTags(spieler.name()) + "<gray>:")));
        alle.stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(VerstossRecord::nummer).reversed())
                .limit(10)
                .forEach(v -> {
                    String kennung = VerstossKennung.kennung(v);
                    String vorschlag = "/punish-edit show verstoss " + spieler.name() + " " + v.nummer();
                    zeilen.add(mini.deserialize("<gray>#<white>" + v.nummer() + "<gray> ["
                                    + mini.escapeTags(v.stufe().schluessel()) + "] <white>"
                                    + mini.escapeTags(kennung))
                            .hoverEvent(HoverEvent.showText(
                                    mini.deserialize("<gray>Klicken für Details")))
                            .clickEvent(ClickEvent.suggestCommand(vorschlag)));
                });
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeWarn(BefehlsSender sender, String zielName, String nummerRoh) {
        Optional<CachedPlayer> ziel = befehl.zielAufloesen(zielName);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", zielName));
            return;
        }
        CachedPlayer spieler = ziel.get();
        befehl.sendeSchutzHinweis(sender, spieler.name(), befehl.schutzErgebnis(spieler.uuid()));
        List<WarnRecord> alle;
        try {
            alle = dienste.warnService().findeWarns(spieler.uuid());
        } catch (Exception e) {
            LOG.warn("Punish-Edit-Show Warns für {} fehlgeschlagen.", spieler.uuid(), e);
            return;
        }
        if (alle == null || alle.isEmpty()) {
            messageService.senden(sender, MessageKeys.WARNS_LEER, Map.of("spieler", spieler.name()));
            return;
        }
        var mini = MiniMessageUtil.miniMessage();
        if (nummerRoh != null && !nummerRoh.isBlank()) {
            Optional<Integer> nummer = eingaben.parseNummer(nummerRoh);
            if (nummer.isEmpty()) {
                messageService.senden(sender, MessageKeys.NUMMER_UNGUELTIG, Map.of("nummer", nummerRoh));
                return;
            }
            WarnRecord treffer = null;
            for (WarnRecord w : alle) {
                if (w != null && w.nummer() == nummer.get()) {
                    treffer = w;
                    break;
                }
            }
            if (treffer == null) {
                messageService.senden(sender, MessageKeys.WARN_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            List<Component> zeilen = new ArrayList<>();
            zeilen.add(messageService.mitPraefix(mini.deserialize("<yellow>Warnung <white>#" + treffer.nummer()
                    + "<yellow> für <white>" + mini.escapeTags(spieler.name()))));
            zeilen.add(mini.deserialize("<gray>Grund: <white>" + mini.escapeTags(treffer.grund())));
            zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(treffer.ausfuehrer())
                    + " <gray>am <white>" + mini.escapeTags(ZeitFormat.formatZeitpunkt(treffer.erstelltAm()))));
            String basis = "/punish-edit warn " + spieler.name() + " " + treffer.nummer() + " grund=";
            zeilen.add(mini.deserialize("<green>[Grund ändern]")
                    .clickEvent(ClickEvent.suggestCommand(basis))
                    .hoverEvent(HoverEvent.showText(
                            mini.deserialize("<gray>Klicken zum Übernehmen"))));
            messageService.sendeBlock(sender, zeilen);
            return;
        }
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(
                mini.deserialize("<gray>Warnungen von <white>" + mini.escapeTags(spieler.name()) + "<gray>:")));
        alle.stream().filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(WarnRecord::nummer).reversed()).limit(10)
                .forEach(w -> zeilen.add(mini.deserialize("<gray>#<white>" + w.nummer() + "<gray> – <white>"
                                + mini.escapeTags(WarnCommand.vorschau(w)))
                        .hoverEvent(HoverEvent.showText(
                                mini.deserialize("<gray>Klicken für Details")))
                        .clickEvent(ClickEvent.suggestCommand(
                                "/punish-edit show warn " + spieler.name() + " " + w.nummer()))));
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeNotiz(BefehlsSender sender, String zielName, String nummerRoh) {
        Optional<CachedPlayer> ziel = befehl.zielAufloesen(zielName);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", zielName));
            return;
        }
        CachedPlayer spieler = ziel.get();
        befehl.sendeSchutzHinweis(sender, spieler.name(), befehl.schutzErgebnis(spieler.uuid()));
        List<NoteRecord> alle;
        try {
            alle = dienste.noteService().findeNotizen(spieler.uuid());
        } catch (Exception e) {
            LOG.warn("Punish-Edit-Show Notizen für {} fehlgeschlagen.", spieler.uuid(), e);
            return;
        }
        if (alle == null || alle.isEmpty()) {
            messageService.senden(sender, MessageKeys.NOTIZEN_LEER, Map.of("spieler", spieler.name()));
            return;
        }
        var mini = MiniMessageUtil.miniMessage();
        if (nummerRoh != null && !nummerRoh.isBlank()) {
            Optional<Integer> nummer = eingaben.parseNummer(nummerRoh);
            if (nummer.isEmpty()) {
                messageService.senden(sender, MessageKeys.NUMMER_UNGUELTIG, Map.of("nummer", nummerRoh));
                return;
            }
            NoteRecord treffer = null;
            for (NoteRecord n : alle) {
                if (n != null && n.nummer() == nummer.get()) {
                    treffer = n;
                    break;
                }
            }
            if (treffer == null) {
                messageService.senden(sender, MessageKeys.NOTE_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            List<Component> zeilen = new ArrayList<>();
            zeilen.add(messageService.mitPraefix(mini.deserialize("<yellow>Notiz <white>#" + treffer.nummer()
                    + "<yellow> für <white>" + mini.escapeTags(spieler.name()))));
            zeilen.add(mini.deserialize("<gray>Text: <white>" + mini.escapeTags(treffer.text())));
            zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(treffer.ausfuehrer())
                    + " <gray>am <white>" + mini.escapeTags(ZeitFormat.formatZeitpunkt(treffer.erstelltAm()))));
            String basis = "/punish-edit note " + spieler.name() + " " + treffer.nummer() + " text=";
            zeilen.add(mini.deserialize("<green>[Text ändern]")
                    .clickEvent(ClickEvent.suggestCommand(basis))
                    .hoverEvent(HoverEvent.showText(
                            mini.deserialize("<gray>Klicken zum Übernehmen"))));
            messageService.sendeBlock(sender, zeilen);
            return;
        }
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(
                mini.deserialize("<gray>Notizen von <white>" + mini.escapeTags(spieler.name()) + "<gray>:")));
        alle.stream().filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(NoteRecord::nummer).reversed()).limit(10)
                .forEach(n -> zeilen.add(mini.deserialize("<gray>#<white>" + n.nummer() + "<gray> – <white>"
                                + mini.escapeTags(PunishNoteCommand.vorschau(n)))
                        .hoverEvent(HoverEvent.showText(
                                mini.deserialize("<gray>Klicken für Details")))
                        .clickEvent(ClickEvent.suggestCommand(
                                "/punish-edit show note " + spieler.name() + " " + n.nummer()))));
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeBan(BefehlsSender sender, String zielName, ServerScope scope) {
        Optional<CachedPlayer> ziel = befehl.zielAufloesen(zielName);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", zielName));
            return;
        }
        CachedPlayer spieler = ziel.get();
        befehl.sendeSchutzHinweis(sender, spieler.name(), befehl.schutzErgebnis(spieler.uuid()));
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.banService().finden(spieler.uuid(), scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEBANNT, Map.of("spieler", spieler.name()));
            return;
        }
        var b = aktiv.get();
        var mini = MiniMessageUtil.miniMessage();
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(
                mini.deserialize("<yellow>Bann für <white>" + mini.escapeTags(spieler.name()))));
        zeilen.add(mini.deserialize("<gray>Grund: <white>" + mini.escapeTags(b.grund())));
        String ablauf = b.istPermanent() ? "Permanent" : ZeitFormat.formatZeitpunkt(b.ablaufAm());
        String rest = b.istPermanent() ? "–" : ZeitFormat.formatRestzeit(b.verbleibendeMillis(jetzt));
        zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(b.ausfuehrer())
                + " <gray>bis <white>" + mini.escapeTags(ablauf) + " <gray>(noch " + mini.escapeTags(rest) + ")"));
        zeilen.add(mini.deserialize("<gray>Scope: <white>" + mini.escapeTags(b.scope().anzeige())));
        String basis = "/punish-edit ban " + spieler.name() + " grund= " + b.scope().alsFlag();
        zeilen.add(mini.deserialize("<green>[Bearbeiten]")
                .clickEvent(ClickEvent.suggestCommand(basis))
                .hoverEvent(HoverEvent.showText(
                        mini.deserialize("<gray>Grund vor dem Scope-Flag ergänzen"))));
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeMute(BefehlsSender sender, String zielName, ServerScope scope) {
        Optional<CachedPlayer> ziel = befehl.zielAufloesen(zielName);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", zielName));
            return;
        }
        CachedPlayer spieler = ziel.get();
        befehl.sendeSchutzHinweis(sender, spieler.name(), befehl.schutzErgebnis(spieler.uuid()));
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.muteService().finden(spieler.uuid(), scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEMUTET, Map.of("spieler", spieler.name()));
            return;
        }
        var m = aktiv.get();
        var mini = MiniMessageUtil.miniMessage();
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(
                mini.deserialize("<yellow>Mute für <white>" + mini.escapeTags(spieler.name()))));
        zeilen.add(mini.deserialize("<gray>Grund: <white>" + mini.escapeTags(m.grund())));
        zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(m.ausfuehrer())
                + " <gray>bis <white>" + mini.escapeTags(ZeitFormat.formatZeitpunkt(m.ablaufAm()))
                + " <gray>(noch " + mini.escapeTags(ZeitFormat.formatRestzeit(m.verbleibendeMillis(jetzt))) + ")"));
        zeilen.add(mini.deserialize("<gray>Scope: <white>" + mini.escapeTags(m.scope().anzeige())));
        String basis = "/punish-edit mute " + spieler.name() + " grund= " + m.scope().alsFlag();
        zeilen.add(mini.deserialize("<green>[Bearbeiten]")
                .clickEvent(ClickEvent.suggestCommand(basis))
                .hoverEvent(HoverEvent.showText(
                        mini.deserialize("<gray>Grund vor dem Scope-Flag ergänzen"))));
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeTimeout(BefehlsSender sender, String zielName, ServerScope scope) {
        Optional<CachedPlayer> ziel = befehl.zielAufloesen(zielName);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", zielName));
            return;
        }
        CachedPlayer spieler = ziel.get();
        befehl.sendeSchutzHinweis(sender, spieler.name(), befehl.schutzErgebnis(spieler.uuid()));
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.timeoutService().finden(spieler.uuid(), scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT, Map.of("spieler", spieler.name()));
            return;
        }
        var t = aktiv.get();
        var mini = MiniMessageUtil.miniMessage();
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(
                mini.deserialize("<yellow>Timeout für <white>" + mini.escapeTags(spieler.name()))));
        zeilen.add(mini.deserialize("<gray>Grund: <white>" + mini.escapeTags(t.grund())));
        zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(t.ausfuehrer())
                + " <gray>bis <white>" + mini.escapeTags(ZeitFormat.formatZeitpunkt(t.ablaufAm()))
                + " <gray>(noch " + mini.escapeTags(ZeitFormat.formatRestzeit(t.verbleibendeMillis(jetzt))) + ")"));
        zeilen.add(mini.deserialize("<gray>Scope: <white>" + mini.escapeTags(t.scope().anzeige())));
        String basis = "/punish-edit timeout " + spieler.name() + " grund= " + t.scope().alsFlag();
        zeilen.add(mini.deserialize("<green>[Bearbeiten]")
                .clickEvent(ClickEvent.suggestCommand(basis))
                .hoverEvent(HoverEvent.showText(
                        mini.deserialize("<gray>Grund vor dem Scope-Flag ergänzen"))));
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeBanIp(BefehlsSender sender, String eingabe, ServerScope scope) {
        Optional<PunishEditCommand.IpZiel> ziel = befehl.ipAufloesen(eingabe);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", eingabe));
            return;
        }
        String ip = ziel.get().ip();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.ipBanService().ipFinden(ip, scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEBANNT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
            return;
        }
        var b = aktiv.get();
        var mini = MiniMessageUtil.miniMessage();
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(mini.deserialize("<yellow>IP-Bann für <white>"
                + mini.escapeTags(PunishStatusCommand.maskeIp(sender, ip)))));
        zeilen.add(mini.deserialize("<gray>Grund: <white>" + mini.escapeTags(b.grund())));
        String ablauf = b.istPermanent() ? "Permanent" : ZeitFormat.formatZeitpunkt(b.ablaufAm());
        zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(b.ausfuehrer())
                + " <gray>bis <white>" + mini.escapeTags(ablauf)));
        zeilen.add(mini.deserialize("<gray>Scope: <white>" + mini.escapeTags(b.scope().anzeige())));
        if (sender.hatRecht(Permissions.PUNISH_ALTS.node())) {
            String basis = "/punish-edit ban-ip " + ip + " grund= " + b.scope().alsFlag();
            zeilen.add(mini.deserialize("<green>[Bearbeiten]")
                    .clickEvent(ClickEvent.suggestCommand(basis))
                    .hoverEvent(HoverEvent.showText(
                            mini.deserialize("<gray>Grund vor dem Scope-Flag ergänzen"))));
        }
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeMuteIp(BefehlsSender sender, String eingabe, ServerScope scope) {
        Optional<PunishEditCommand.IpZiel> ziel = befehl.ipAufloesen(eingabe);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", eingabe));
            return;
        }
        String ip = ziel.get().ip();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.ipMuteService().finden(ip, scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEMUTET_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
            return;
        }
        var m = aktiv.get();
        var mini = MiniMessageUtil.miniMessage();
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(mini.deserialize("<yellow>IP-Mute für <white>"
                + mini.escapeTags(PunishStatusCommand.maskeIp(sender, ip)))));
        zeilen.add(mini.deserialize("<gray>Grund: <white>" + mini.escapeTags(m.grund())));
        zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(m.ausfuehrer())
                + " <gray>bis <white>" + mini.escapeTags(ZeitFormat.formatZeitpunkt(m.ablaufAm()))
                + " <gray>(noch " + mini.escapeTags(ZeitFormat.formatRestzeit(m.verbleibendeMillis(jetzt))) + ")"));
        if (sender.hatRecht(Permissions.PUNISH_ALTS.node())) {
            String basis = "/punish-edit mute-ip " + ip + " grund= " + m.scope().alsFlag();
            zeilen.add(mini.deserialize("<green>[Bearbeiten]")
                    .clickEvent(ClickEvent.suggestCommand(basis))
                    .hoverEvent(HoverEvent.showText(
                            mini.deserialize("<gray>Grund vor dem Scope-Flag ergänzen"))));
        }
        messageService.sendeBlock(sender, zeilen);
    }

    private void zeigeTimeoutIp(BefehlsSender sender, String eingabe, ServerScope scope) {
        Optional<PunishEditCommand.IpZiel> ziel = befehl.ipAufloesen(eingabe);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", eingabe));
            return;
        }
        String ip = ziel.get().ip();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.ipTimeoutService().finden(ip, scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
            return;
        }
        var t = aktiv.get();
        var mini = MiniMessageUtil.miniMessage();
        List<Component> zeilen = new ArrayList<>();
        zeilen.add(messageService.mitPraefix(mini.deserialize("<yellow>IP-Timeout für <white>"
                + mini.escapeTags(PunishStatusCommand.maskeIp(sender, ip)))));
        zeilen.add(mini.deserialize("<gray>Grund: <white>" + mini.escapeTags(t.grund())));
        zeilen.add(mini.deserialize("<gray>Von <white>" + mini.escapeTags(t.ausfuehrer())
                + " <gray>bis <white>" + mini.escapeTags(ZeitFormat.formatZeitpunkt(t.ablaufAm()))
                + " <gray>(noch " + mini.escapeTags(ZeitFormat.formatRestzeit(t.verbleibendeMillis(jetzt))) + ")"));
        if (sender.hatRecht(Permissions.PUNISH_ALTS.node())) {
            String basis = "/punish-edit timeout-ip " + ip + " grund= " + t.scope().alsFlag();
            zeilen.add(mini.deserialize("<green>[Bearbeiten]")
                    .clickEvent(ClickEvent.suggestCommand(basis))
                    .hoverEvent(HoverEvent.showText(
                            mini.deserialize("<gray>Grund vor dem Scope-Flag ergänzen"))));
        }
        messageService.sendeBlock(sender, zeilen);
    }
}

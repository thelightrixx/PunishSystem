package de.lightrixx.punish.command;

import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.EditTypen;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.model.NoteRecord;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.model.VerstossRecord;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.model.WarnRecord;
import de.lightrixx.punish.service.BanService;
import de.lightrixx.punish.service.IpBanService;
import de.lightrixx.punish.service.IpMuteService;
import de.lightrixx.punish.service.IpTimeoutService;
import de.lightrixx.punish.service.Limits;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.MuteService;
import de.lightrixx.punish.service.NoteService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.service.TimeoutService;
import de.lightrixx.punish.service.VerstossService;
import de.lightrixx.punish.service.WarnService;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.TimeParser;
import de.lightrixx.punish.util.ZeitFormat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class PunishEditCommand extends PunishCommand {

    static final String MODUS_SHOW = "show";

    static final String TYP_VERSTOSS = "verstoss";
    static final String TYP_WARN = "warn";
    static final String TYP_NOTE = "note";
    static final String TYP_BAN = "ban";
    static final String TYP_MUTE = "mute";
    static final String TYP_TIMEOUT = "timeout";
    static final String TYP_BAN_IP = "ban-ip";
    static final String TYP_MUTE_IP = "mute-ip";
    static final String TYP_TIMEOUT_IP = "timeout-ip";

    public record Dienste(
            VerstossService verstossService,
            WarnService warnService,
            NoteService noteService,
            BanService banService,
            MuteService muteService,
            TimeoutService timeoutService,
            IpBanService ipBanService,
            IpMuteService ipMuteService,
            IpTimeoutService ipTimeoutService) {
        public Dienste {
            Objects.requireNonNull(verstossService, "Der VerstossService darf nicht null sein.");
            Objects.requireNonNull(warnService, "Der WarnService darf nicht null sein.");
            Objects.requireNonNull(noteService, "Der NoteService darf nicht null sein.");
            Objects.requireNonNull(banService, "Der BanService darf nicht null sein.");
            Objects.requireNonNull(muteService, "Der MuteService darf nicht null sein.");
            Objects.requireNonNull(timeoutService, "Der TimeoutService darf nicht null sein.");
            Objects.requireNonNull(ipBanService, "Der IpBanService darf nicht null sein.");
            Objects.requireNonNull(ipMuteService, "Der IpMuteService darf nicht null sein.");
            Objects.requireNonNull(ipTimeoutService, "Der IpTimeoutService darf nicht null sein.");
        }
    }

    private final Dienste dienste;
    private final PunishEditEingaben eingaben;
    private final PunishEditAnzeige anzeige;
    private final PunishEditVorschlaege vorschlaege;

    @SuppressWarnings("checkstyle:parameternumber")
    public PunishEditCommand(MessageService messageService,
                             Konfiguration configManager,
                             ProtectionService protectionService,
                             PlayerCache playerCache,
                             VerstossService verstossService,
                             WarnService warnService,
                             NoteService noteService,
                             BanService banService,
                             MuteService muteService,
                             TimeoutService timeoutService,
                             IpBanService ipBanService,
                             IpMuteService ipMuteService,
                             IpTimeoutService ipTimeoutService,
                             TimeParser timeParser,
                             AuftragsPlaner taskScheduler,
                             SpielerVerzeichnis verzeichnis) {
        this(messageService, configManager, protectionService, playerCache, timeParser, taskScheduler, verzeichnis,
                new Dienste(verstossService, warnService, noteService, banService, muteService, timeoutService,
                        ipBanService, ipMuteService, ipTimeoutService));
    }

    public PunishEditCommand(MessageService messageService,
                             Konfiguration configManager,
                             ProtectionService protectionService,
                             PlayerCache playerCache,
                             TimeParser timeParser,
                             AuftragsPlaner taskScheduler,
                             SpielerVerzeichnis verzeichnis,
                             Dienste dienste) {
        super(messageService, configManager, protectionService, playerCache, taskScheduler,
                Objects.requireNonNull(verzeichnis, "Das Spielerverzeichnis darf nicht null sein."));
        this.dienste = Objects.requireNonNull(dienste, "Die Edit-Dienste dürfen nicht null sein.");
        this.eingaben = new PunishEditEingaben(timeParser);
        this.anzeige = new PunishEditAnzeige(this, dienste, eingaben);
        this.vorschlaege = new PunishEditVorschlaege(this, dienste);
    }

    @Override
    protected String recht() {
        return Permissions.PUNISH_EDIT.node();
    }

    @Override
    public boolean unterstuetztScope() {
        return true;
    }

    @Override
    public boolean hatRecht(BefehlsSender sender, String[] args) {
        if (sender == null) {
            return false;
        }
        if (sender.hatRecht(Permissions.PUNISH_EDIT.node())) {
            return true;
        }
        String[] check = args == null ? new String[0] : args;
        String typArg = "";
        if (check.length >= 1) {
            if (MODUS_SHOW.equalsIgnoreCase(check[0]) && check.length >= 2) {
                typArg = check[1];
            } else {
                typArg = check[0];
            }
        }
        String typ = normalisiereTyp(typArg);
        if (typ == null) {
            return sender.hatRecht(Permissions.PUNISH_VERSTOSS.node())
                    || sender.hatRecht(Permissions.PUNISH_VERSTOSS_EDIT.node())
                    || sender.hatRecht(Permissions.PUNISH_WARN.node())
                    || sender.hatRecht(Permissions.PUNISH_NOTE.node())
                    || sender.hatRecht(Permissions.PUNISH_BAN.node())
                    || sender.hatRecht(Permissions.PUNISH_MUTE.node())
                    || sender.hatRecht(Permissions.PUNISH_TIMEOUT.node())
                    || sender.hatRecht(Permissions.PUNISH_BANIP.node())
                    || sender.hatRecht(Permissions.PUNISH_MUTEIP.node())
                    || sender.hatRecht(Permissions.PUNISH_TIMEOUTIP.node());
        }
        return hatTypRecht(sender, typ);
    }

    static boolean hatTypRecht(BefehlsSender sender, String typ) {
        return switch (typ) {
            case TYP_VERSTOSS -> sender.hatRecht(Permissions.PUNISH_VERSTOSS.node())
                    || sender.hatRecht(Permissions.PUNISH_VERSTOSS_EDIT.node());
            case TYP_WARN -> sender.hatRecht(Permissions.PUNISH_WARN.node());
            case TYP_NOTE -> sender.hatRecht(Permissions.PUNISH_NOTE.node());
            case TYP_BAN -> sender.hatRecht(Permissions.PUNISH_BAN.node());
            case TYP_MUTE -> sender.hatRecht(Permissions.PUNISH_MUTE.node());
            case TYP_TIMEOUT -> sender.hatRecht(Permissions.PUNISH_TIMEOUT.node());
            case TYP_BAN_IP -> sender.hatRecht(Permissions.PUNISH_BANIP.node());
            case TYP_MUTE_IP -> sender.hatRecht(Permissions.PUNISH_MUTEIP.node());
            case TYP_TIMEOUT_IP -> sender.hatRecht(Permissions.PUNISH_TIMEOUTIP.node());
            default -> false;
        };
    }

    @Override
    public void ausfuehren(BefehlsSender sender, String[] args) {
        ScopeParser.Ergebnis scope = scopeAusArgsMitUnbekannt(args);
        if (blockiereBeiUngueltigemScope(sender, scope)) {
            return;
        }
        boolean silent = silentAuswerten(sender, scope);
        String[] bereinigt = scope.bereinigteArgs();
        ServerScope scopeSelektor = scope.scope();
        if (bereinigt.length == 0) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        if (MODUS_SHOW.equalsIgnoreCase(bereinigt[0])) {
            anzeige.anzeigen(sender, ohneErstes(bereinigt), scopeSelektor);
            return;
        }
        String typ = normalisiereTyp(bereinigt[0]);
        if (typ == null) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        verarbeitenEdit(sender, typ, ohneErstes(bereinigt), scopeSelektor, silent);
    }

    private void verarbeitenEdit(BefehlsSender sender, String typ, String[] args, ServerScope scope,
                                 boolean silent) {
        if (args.length < 1) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        switch (typ) {
            case TYP_VERSTOSS -> editVerstoss(sender, args, silent);
            case TYP_WARN -> editWarn(sender, args, silent);
            case TYP_NOTE -> editNote(sender, args, silent);
            case TYP_BAN -> editBan(sender, args, scope, silent);
            case TYP_MUTE -> editMute(sender, args, scope, silent);
            case TYP_TIMEOUT -> editTimeout(sender, args, scope, silent);
            case TYP_BAN_IP -> editBanIp(sender, args, scope, silent);
            case TYP_MUTE_IP -> editMuteIp(sender, args, scope, silent);
            case TYP_TIMEOUT_IP -> editTimeoutIp(sender, args, scope, silent);
            default -> messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
        }
    }

    private void editVerstoss(BefehlsSender sender, String[] args, boolean silent) {
        if (args.length < 2) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<CachedPlayer> ziel = zielAufloesen(args[0]);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        CachedPlayer spieler = ziel.get();
        Optional<Integer> nummer = eingaben.parseNummer(args[1]);
        if (nummer.isEmpty()) {
            messageService.senden(sender, MessageKeys.NUMMER_UNGUELTIG, Map.of("nummer", args[1]));
            return;
        }
        mitSchutz(sender, args, spieler, ProtectionService.IgnoreTyp.VERSTOSS, TYP_VERSTOSS, () -> {
            if (dienste.verstossService().istAutoBannAktiv(spieler.uuid())) {
                messageService.senden(sender, MessageKeys.AUTO_BANN_AKTIV, Map.of("spieler", spieler.name()));
                return;
            }
            List<VerstossRecord> alle;
            try {
                alle = dienste.verstossService().findeVerstoesse(spieler.uuid());
            } catch (Exception e) {
                LOG.warn("Verstoß-Edit: Laden für {} fehlgeschlagen.", spieler.uuid(), e);
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            VerstossRecord alt = null;
            if (alle != null) {
                for (VerstossRecord v : alle) {
                    if (v != null && v.nummer() == nummer.get()) {
                        alt = v;
                        break;
                    }
                }
            }
            if (alt == null) {
                messageService.senden(sender, MessageKeys.VERSTOSS_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            int start = 2 + eingaben.skipVorschauTokens(args, 1, nummer.get(), alt);
            Felder felder = eingaben.parseFelder(args, start);
            if (felder.stufeUngueltig) {
                messageService.senden(sender, MessageKeys.LEVEL_UNGUELTIG, Map.of("level", felder.stufeRoh));
                return;
            }
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            String neuerGrund = felder.grund;
            if (neuerGrund == null || neuerGrund.isBlank()) {
                if (felder.stufe != null) {
                    neuerGrund = alt.grund();
                } else {
                    messageService.senden(sender, MessageKeys.KEIN_GRUND);
                    return;
                }
            }
            boolean ok = dienste.verstossService().bearbeiten(spieler.uuid(), spieler.name(), nummer.get(),
                    neuerGrund, felder.stufe, ausfuehrerName(sender), silent);
            if (!ok) {
                messageService.senden(sender, MessageKeys.VERSTOSS_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            VerstossStufe effektiveStufe = felder.stufe != null ? felder.stufe : alt.stufe();
            messageService.senden(sender, MessageKeys.VERSTOSS_EDIT_ERFOLG, Map.of(
                    "spieler", spieler.name(),
                    "id", String.valueOf(nummer.get()),
                    "stufe", effektiveStufe.schluessel(),
                    "grund", neuerGrund));
        });
    }

    private void editWarn(BefehlsSender sender, String[] args, boolean silent) {
        if (args.length < 2) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<CachedPlayer> ziel = zielAufloesen(args[0]);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        CachedPlayer spieler = ziel.get();
        Optional<Integer> nummer = eingaben.parseNummer(args[1]);
        if (nummer.isEmpty()) {
            messageService.senden(sender, MessageKeys.NUMMER_UNGUELTIG, Map.of("nummer", args[1]));
            return;
        }
        mitSchutz(sender, args, spieler, ProtectionService.IgnoreTyp.WARN, TYP_WARN, () -> {
            List<WarnRecord> alle;
            try {
                alle = dienste.warnService().findeWarns(spieler.uuid());
            } catch (Exception e) {
                LOG.warn("Warn-Edit: Laden für {} fehlgeschlagen.", spieler.uuid(), e);
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            WarnRecord alt = null;
            if (alle != null) {
                for (WarnRecord w : alle) {
                    if (w != null && w.nummer() == nummer.get()) {
                        alt = w;
                        break;
                    }
                }
            }
            if (alt == null) {
                messageService.senden(sender, MessageKeys.WARN_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            int start = 2 + eingaben.skipVorschauTokens(args, 1, nummer.get(), WarnCommand.vorschau(alt));
            // Warns kennen weder Dauer noch Stufe: solche Felder nicht als Grund deuten,
            // aber offensichtlich ungültige Eingaben melden statt sie zu verschlucken.
            Felder felder = eingaben.parseFelder(args, start);
            if (felder.stufeUngueltig) {
                messageService.senden(sender, MessageKeys.LEVEL_UNGUELTIG, Map.of("level", felder.stufeRoh));
                return;
            }
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            String neuerGrund = felder.grund;
            if (neuerGrund == null || neuerGrund.isBlank()) {
                messageService.senden(sender, MessageKeys.KEIN_GRUND);
                return;
            }
            var ok = dienste.warnService().bearbeiten(spieler.uuid(), spieler.name(), nummer.get(),
                    neuerGrund, ausfuehrerName(sender), silent);
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.WARN_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            messageService.senden(sender, MessageKeys.WARN_EDIT_ERFOLG, Map.of(
                    "spieler", spieler.name(),
                    "id", String.valueOf(nummer.get()),
                    "grund", neuerGrund));
        });
    }

    private void editNote(BefehlsSender sender, String[] args, boolean silent) {
        if (args.length < 2) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<CachedPlayer> ziel = zielAufloesen(args[0]);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        CachedPlayer spieler = ziel.get();
        Optional<Integer> nummer = eingaben.parseNummer(args[1]);
        if (nummer.isEmpty()) {
            messageService.senden(sender, MessageKeys.NUMMER_UNGUELTIG, Map.of("nummer", args[1]));
            return;
        }
        mitSchutz(sender, args, spieler, ProtectionService.IgnoreTyp.NOTE, TYP_NOTE, () -> {
            List<NoteRecord> alle;
            try {
                alle = dienste.noteService().findeNotizen(spieler.uuid());
            } catch (Exception e) {
                LOG.warn("Note-Edit: Laden für {} fehlgeschlagen.", spieler.uuid(), e);
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            NoteRecord alt = null;
            if (alle != null) {
                for (NoteRecord n : alle) {
                    if (n != null && n.nummer() == nummer.get()) {
                        alt = n;
                        break;
                    }
                }
            }
            if (alt == null) {
                messageService.senden(sender, MessageKeys.NOTE_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            int start = 2 + eingaben.skipVorschauTokens(args, 1, nummer.get(), PunishNoteCommand.vorschau(alt));
            Felder felder = eingaben.parseFelder(args, start);
            if (felder.stufeUngueltig) {
                messageService.senden(sender, MessageKeys.LEVEL_UNGUELTIG, Map.of("level", felder.stufeRoh));
                return;
            }
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            String neuerText = felder.grund;
            if (neuerText == null || neuerText.isBlank()) {
                messageService.senden(sender, MessageKeys.KEIN_GRUND);
                return;
            }
            var ok = dienste.noteService().bearbeiten(spieler.uuid(), spieler.name(), nummer.get(),
                    neuerText, ausfuehrerName(sender), silent);
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.NOTE_NICHT_GEFUNDEN,
                        Map.of("spieler", spieler.name(), "id", String.valueOf(nummer.get())));
                return;
            }
            messageService.senden(sender, MessageKeys.NOTE_EDIT_ERFOLG, Map.of(
                    "spieler", spieler.name(),
                    "id", String.valueOf(nummer.get())));
        });
    }

    private void editBan(BefehlsSender sender, String[] args, ServerScope scope, boolean silent) {
        if (args.length < 1) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<CachedPlayer> ziel = zielAufloesen(args[0]);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        CachedPlayer spieler = ziel.get();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.banService().finden(spieler.uuid(), scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEBANNT, Map.of("spieler", spieler.name()));
            return;
        }
        if (aktiv.get().autoBann()) {
            messageService.senden(sender, MessageKeys.AUTO_BANN_AKTIV, Map.of("spieler", spieler.name()));
            return;
        }
        mitSchutz(sender, args, spieler, ProtectionService.IgnoreTyp.BAN, TYP_BAN, () -> {
            var erneut = dienste.banService().finden(spieler.uuid(), scope).filter(b -> b.istAktiv(System.currentTimeMillis()));
            if (erneut.isPresent() && !aktiv.equals(erneut)) {
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            if (erneut.isEmpty() || erneut.get().autoBann()) {
                messageService.senden(sender, erneut.isEmpty()
                        ? MessageKeys.NICHT_GEBANNT : MessageKeys.AUTO_BANN_AKTIV,
                        Map.of("spieler", spieler.name()));
                return;
            }
            Felder felder = eingaben.parseFelderMitLegacyDauer(args, 1);
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            if (felder.perm && (sender == null || !sender.hatRecht(Permissions.PUNISH_PERMABANN.node()))) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            if (erneut.get().istPermanent() && felder.dauerMillis != null && (sender == null
                    || !sender.hatRecht(Permissions.PUNISH_PERMABANN.node()))) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            if (felder.perm) {
                String permGrund = felder.grund;
                if (permGrund != null && permGrund.isBlank()) {
                    permGrund = null;
                }
                var permOk = dienste.banService().bearbeitenPermanent(spieler.uuid(), spieler.name(), permGrund,
                        ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
                if (permOk.isEmpty()) {
                    messageService.senden(sender, MessageKeys.NICHT_GEBANNT, Map.of("spieler", spieler.name()));
                    return;
                }
                messageService.senden(sender, MessageKeys.BAN_EDIT_ERFOLG, Map.of(
                        "spieler", spieler.name(),
                        "grund", permOk.get().grund(),
                        "dauer", Limits.PERMANENT_ANZEIGE));
                return;
            }
            Long dauer = felder.dauerMillis;
            String neuerGrund = felder.grund;
            if (dauer == null && (neuerGrund == null || neuerGrund.isBlank())) {
                messageService.senden(sender, MessageKeys.PUNISH_EDIT_KEIN_FELD);
                return;
            }
            if (neuerGrund != null && neuerGrund.isBlank()) {
                neuerGrund = null;
            }
            if (dauer == null && erneut.get().istPermanent()) {
                var permOk = dienste.banService().bearbeitenPermanent(spieler.uuid(), spieler.name(), neuerGrund,
                        ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
                if (permOk.isEmpty()) {
                    messageService.senden(sender, MessageKeys.NICHT_GEBANNT, Map.of("spieler", spieler.name()));
                    return;
                }
                messageService.senden(sender, MessageKeys.BAN_EDIT_ERFOLG, Map.of(
                        "spieler", spieler.name(),
                        "dauer", Limits.PERMANENT_ANZEIGE,
                        "grund", permOk.get().grund()));
                return;
            }
            boolean nurGrund = dauer == null && neuerGrund != null && !neuerGrund.isBlank();
            if (dauer == null) {
                dauer = erneut.get().verbleibendeMillis(System.currentTimeMillis());
                if (dauer <= 0) {
                    messageService.senden(sender, MessageKeys.NICHT_GEBANNT,
                            Map.of("spieler", spieler.name()));
                    return;
                }
            }
            if (!istAblaufMoeglich(dauer)) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            long max = configManager.banMaxMinuten() * 60000L;
            if (!nurGrund && dauer > max) {
                messageService.senden(sender, MessageKeys.LIMIT_UEBERSCHRITTEN,
                        Map.of("max", String.valueOf(configManager.banMaxMinuten())));
                return;
            }
            long min = configManager.banMinMinuten() * 60000L;
            if (!nurGrund && dauer < min) {
                messageService.senden(sender, MessageKeys.LIMIT_UNTERSCHRITTEN,
                        Map.of("min", String.valueOf(configManager.banMinMinuten())));
                return;
            }
            var ok = dienste.banService().bearbeiten(spieler.uuid(), spieler.name(), dauer, neuerGrund,
                    ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_GEBANNT, Map.of("spieler", spieler.name()));
                return;
            }
            messageService.senden(sender, MessageKeys.BAN_EDIT_ERFOLG, Map.of(
                    "spieler", spieler.name(),
                    "dauer", ZeitFormat.formatRestzeit(dauer),
                    "grund", ok.get().grund()));
        });
    }

    private void editMute(BefehlsSender sender, String[] args, ServerScope scope, boolean silent) {
        if (args.length < 1) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<CachedPlayer> ziel = zielAufloesen(args[0]);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        CachedPlayer spieler = ziel.get();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.muteService().finden(spieler.uuid(), scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEMUTET, Map.of("spieler", spieler.name()));
            return;
        }
        mitSchutz(sender, args, spieler, ProtectionService.IgnoreTyp.MUTE, TYP_MUTE, () -> {
            var erneut = dienste.muteService().finden(spieler.uuid(), scope)
                    .filter(b -> b.istAktiv(System.currentTimeMillis()));
            if (erneut.isPresent() && !aktiv.equals(erneut)) {
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            if (erneut.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_GEMUTET, Map.of("spieler", spieler.name()));
                return;
            }
            Felder felder = eingaben.parseFelderMitLegacyDauer(args, 1);
            if (felder.perm) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            Long dauer = felder.dauerMillis;
            String neuerGrund = felder.grund;
            if (dauer == null && (neuerGrund == null || neuerGrund.isBlank())) {
                messageService.senden(sender, MessageKeys.PUNISH_EDIT_KEIN_FELD);
                return;
            }
            boolean nurGrund = dauer == null;
            if (dauer == null) {
                dauer = Math.max(1L, erneut.get().verbleibendeMillis(System.currentTimeMillis()));
            }
            if (!istAblaufMoeglich(dauer)) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            long max = configManager.muteMaxMinuten() * 60000L;
            if (!nurGrund && dauer > max) {
                messageService.senden(sender, MessageKeys.LIMIT_UEBERSCHRITTEN,
                        Map.of("max", String.valueOf(configManager.muteMaxMinuten())));
                return;
            }
            if (neuerGrund != null && neuerGrund.isBlank()) {
                neuerGrund = null;
            }
            var ok = dienste.muteService().bearbeiten(spieler.uuid(), spieler.name(), dauer, neuerGrund,
                    ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_GEMUTET, Map.of("spieler", spieler.name()));
                return;
            }
            messageService.senden(sender, MessageKeys.MUTE_EDIT_ERFOLG, Map.of(
                    "spieler", spieler.name(),
                    "dauer", ZeitFormat.formatRestzeit(dauer),
                    "grund", ok.get().grund()));
        });
    }

    private void editTimeout(BefehlsSender sender, String[] args, ServerScope scope, boolean silent) {
        if (args.length < 1) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<CachedPlayer> ziel = zielAufloesen(args[0]);
        if (ziel.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        CachedPlayer spieler = ziel.get();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.timeoutService().finden(spieler.uuid(), scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT, Map.of("spieler", spieler.name()));
            return;
        }
        mitSchutz(sender, args, spieler, ProtectionService.IgnoreTyp.TIMEOUT, TYP_TIMEOUT, () -> {
            var erneut = dienste.timeoutService().finden(spieler.uuid(), scope)
                    .filter(b -> b.istAktiv(System.currentTimeMillis()));
            if (erneut.isPresent() && !aktiv.equals(erneut)) {
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            if (erneut.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT, Map.of("spieler", spieler.name()));
                return;
            }
            Felder felder = eingaben.parseFelderMitLegacyDauer(args, 1);
            if (felder.perm) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            Long dauer = felder.dauerMillis;
            String neuerGrund = felder.grund;
            if (dauer == null && (neuerGrund == null || neuerGrund.isBlank())) {
                messageService.senden(sender, MessageKeys.PUNISH_EDIT_KEIN_FELD);
                return;
            }
            boolean nurGrund = dauer == null;
            if (dauer == null) {
                dauer = Math.max(1L, erneut.get().verbleibendeMillis(System.currentTimeMillis()));
            }
            if (!istAblaufMoeglich(dauer)) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            long max = configManager.timeoutMaxMinuten() * 60000L;
            if (!nurGrund && dauer > max) {
                messageService.senden(sender, MessageKeys.LIMIT_UEBERSCHRITTEN,
                        Map.of("max", String.valueOf(configManager.timeoutMaxMinuten())));
                return;
            }
            if (neuerGrund != null && neuerGrund.isBlank()) {
                neuerGrund = null;
            }
            var ok = dienste.timeoutService().bearbeiten(spieler.uuid(), spieler.name(), dauer, neuerGrund,
                    ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT, Map.of("spieler", spieler.name()));
                return;
            }
            messageService.senden(sender, MessageKeys.TIMEOUT_EDIT_ERFOLG, Map.of(
                    "spieler", spieler.name(),
                    "dauer", ZeitFormat.formatRestzeit(dauer),
                    "grund", ok.get().grund()));
        });
    }

    private void editBanIp(BefehlsSender sender, String[] args, ServerScope scope, boolean silent) {
        if (args.length < 1) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<IpZiel> roh = ipAufloesen(args[0]);
        if (roh.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        String ip = roh.get().ip();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.ipBanService().ipFinden(ip, scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEBANNT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
            return;
        }
        Runnable fortsetzung = () -> {
            var erneut = dienste.ipBanService().ipFinden(ip, scope)
                    .filter(b -> b.istAktiv(System.currentTimeMillis()));
            if (erneut.isPresent() && !aktiv.equals(erneut)) {
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            if (erneut.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_GEBANNT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
                return;
            }
            Felder felder = eingaben.parseFelderMitLegacyDauer(args, 1);
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            if (felder.perm && (sender == null || !sender.hatRecht(Permissions.PUNISH_PERMABANN.node()))) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            if (erneut.get().istPermanent() && felder.dauerMillis != null && (sender == null
                    || !sender.hatRecht(Permissions.PUNISH_PERMABANN.node()))) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            Long dauer = felder.perm ? null : felder.dauerMillis;
            String neuerGrund = felder.grund;
            if (dauer == null && !felder.perm && (neuerGrund == null || neuerGrund.isBlank())) {
                messageService.senden(sender, MessageKeys.PUNISH_EDIT_KEIN_FELD);
                return;
            }
            boolean nurGrund = dauer == null && !felder.perm
                    && neuerGrund != null && !neuerGrund.isBlank()
                    && !erneut.get().istPermanent();
            if (nurGrund) {
                dauer = erneut.get().verbleibendeMillis(System.currentTimeMillis());
                if (dauer <= 0) {
                    messageService.senden(sender, MessageKeys.NICHT_GEBANNT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
                    return;
                }
            }
            if (dauer != null) {
                if (!istAblaufMoeglich(dauer)) {
                    messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                    return;
                }
                long max = configManager.banMaxMinuten() * 60000L;
                if (!nurGrund && dauer > max) {
                    messageService.senden(sender, MessageKeys.LIMIT_UEBERSCHRITTEN,
                            Map.of("max", String.valueOf(configManager.banMaxMinuten())));
                    return;
                }
                long min = configManager.banMinMinuten() * 60000L;
                if (!nurGrund && dauer < min) {
                    messageService.senden(sender, MessageKeys.LIMIT_UNTERSCHRITTEN,
                            Map.of("min", String.valueOf(configManager.banMinMinuten())));
                    return;
                }
            }
            if (neuerGrund != null && neuerGrund.isBlank()) {
                neuerGrund = null;
            }
            var ok = dienste.ipBanService().ipBannBearbeiten(ip, dauer, neuerGrund,
                    ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_GEBANNT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
                return;
            }
            String dauerText = dauer != null ? ZeitFormat.formatRestzeit(dauer) : "Permanent";
            messageService.senden(sender, MessageKeys.IP_BAN_EDIT_ERFOLG, Map.of(
                    "ip", PunishStatusCommand.maskeIp(sender, ok.get().ip()),
                    "dauer", dauerText,
                    "grund", ok.get().grund()));
        };
        if (roh.get().spieler() != null) {
            mitSchutz(sender, args, roh.get().spieler(), ProtectionService.IgnoreTyp.BAN, TYP_BAN_IP, fortsetzung);
        } else {
            fortsetzung.run();
        }
    }

    private void editMuteIp(BefehlsSender sender, String[] args, ServerScope scope, boolean silent) {
        if (args.length < 1) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<IpZiel> roh = ipAufloesen(args[0]);
        if (roh.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        String ip = roh.get().ip();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.ipMuteService().finden(ip, scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_GEMUTET_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
            return;
        }
        Runnable fortsetzung = () -> {
            var erneut = dienste.ipMuteService().finden(ip, scope)
                    .filter(b -> b.istAktiv(System.currentTimeMillis()));
            if (erneut.isPresent() && !aktiv.equals(erneut)) {
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            if (erneut.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_GEMUTET_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
                return;
            }
            Felder felder = eingaben.parseFelderMitLegacyDauer(args, 1);
            if (felder.perm) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            Long dauer = felder.dauerMillis;
            String neuerGrund = felder.grund;
            if (dauer == null && (neuerGrund == null || neuerGrund.isBlank())) {
                messageService.senden(sender, MessageKeys.PUNISH_EDIT_KEIN_FELD);
                return;
            }
            boolean nurGrund = dauer == null;
            if (dauer == null) {
                dauer = Math.max(1L, erneut.get().verbleibendeMillis(System.currentTimeMillis()));
            }
            if (!istAblaufMoeglich(dauer)) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            long max = configManager.muteMaxMinuten() * 60000L;
            if (!nurGrund && dauer > max) {
                messageService.senden(sender, MessageKeys.LIMIT_UEBERSCHRITTEN,
                        Map.of("max", String.valueOf(configManager.muteMaxMinuten())));
                return;
            }
            if (neuerGrund != null && neuerGrund.isBlank()) {
                neuerGrund = null;
            }
            var ok = dienste.ipMuteService().bearbeiten(ip, dauer, neuerGrund,
                    ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_GEMUTET_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
                return;
            }
            messageService.senden(sender, MessageKeys.IP_MUTE_EDIT_ERFOLG, Map.of(
                    "ip", PunishStatusCommand.maskeIp(sender, ok.get().ip()),
                    "dauer", ZeitFormat.formatRestzeit(dauer),
                    "grund", ok.get().grund()));
        };
        if (roh.get().spieler() != null) {
            mitSchutz(sender, args, roh.get().spieler(), ProtectionService.IgnoreTyp.MUTE, TYP_MUTE_IP, fortsetzung);
        } else {
            fortsetzung.run();
        }
    }

    private void editTimeoutIp(BefehlsSender sender, String[] args, ServerScope scope, boolean silent) {
        if (args.length < 1) {
            messageService.senden(sender, MessageKeys.SYNTAX_PUNISH_EDIT);
            return;
        }
        Optional<IpZiel> roh = ipAufloesen(args[0]);
        if (roh.isEmpty()) {
            messageService.senden(sender, MessageKeys.SPIELER_NICHT_GEFUNDEN, Map.of("spieler", args[0]));
            return;
        }
        String ip = roh.get().ip();
        long jetzt = System.currentTimeMillis();
        var aktiv = dienste.ipTimeoutService().finden(ip, scope).filter(b -> b.istAktiv(jetzt));
        if (aktiv.isEmpty()) {
            messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
            return;
        }
        Runnable fortsetzung = () -> {
            var erneut = dienste.ipTimeoutService().finden(ip, scope)
                    .filter(b -> b.istAktiv(System.currentTimeMillis()));
            if (erneut.isPresent() && !aktiv.equals(erneut)) {
                messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
                return;
            }
            if (erneut.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
                return;
            }
            Felder felder = eingaben.parseFelderMitLegacyDauer(args, 1);
            if (felder.perm) {
                messageService.senden(sender, MessageKeys.PERM_NICHT_ERLAUBT);
                return;
            }
            if (felder.dauerUngueltig) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            Long dauer = felder.dauerMillis;
            String neuerGrund = felder.grund;
            if (dauer == null && (neuerGrund == null || neuerGrund.isBlank())) {
                messageService.senden(sender, MessageKeys.PUNISH_EDIT_KEIN_FELD);
                return;
            }
            boolean nurGrund = dauer == null;
            if (dauer == null) {
                dauer = Math.max(1L, erneut.get().verbleibendeMillis(System.currentTimeMillis()));
            }
            if (!istAblaufMoeglich(dauer)) {
                messageService.senden(sender, MessageKeys.DAUER_UNGUELTIG);
                return;
            }
            long max = configManager.timeoutMaxMinuten() * 60000L;
            if (!nurGrund && dauer > max) {
                messageService.senden(sender, MessageKeys.LIMIT_UEBERSCHRITTEN,
                        Map.of("max", String.valueOf(configManager.timeoutMaxMinuten())));
                return;
            }
            if (neuerGrund != null && neuerGrund.isBlank()) {
                neuerGrund = null;
            }
            var ok = dienste.ipTimeoutService().bearbeiten(ip, dauer, neuerGrund,
                    ausfuehrerName(sender), scope, herkunftVon(sender), silent, aktiv.get());
            if (ok.isEmpty()) {
                messageService.senden(sender, MessageKeys.NICHT_IM_TIMEOUT_IP, Map.of("ip", PunishStatusCommand.maskeIp(sender, ip)));
                return;
            }
            messageService.senden(sender, MessageKeys.IP_TIMEOUT_EDIT_ERFOLG, Map.of(
                    "ip", PunishStatusCommand.maskeIp(sender, ok.get().ip()),
                    "dauer", ZeitFormat.formatRestzeit(dauer),
                    "grund", ok.get().grund()));
        };
        if (roh.get().spieler() != null) {
            mitSchutz(sender, args, roh.get().spieler(), ProtectionService.IgnoreTyp.TIMEOUT, TYP_TIMEOUT_IP, fortsetzung);
        } else {
            fortsetzung.run();
        }
    }

    @Override
    public String tooltipFuer(String vorschlag, String[] args) {
        String kategorie = kategorieTooltip(vorschlag);
        if (kategorie != null && !kategorie.isBlank()) {
            return kategorie;
        }
        int position = args == null ? 0 : args.length;
        if (position <= 1) {
            return "Modus oder Typ";
        }
        if (position == 2) {
            return "Typ oder Spieler";
        }
        if (position == 3) {
            return "Spieler";
        }
        return "Feld";
    }

    @Override
    public List<String> vervollstaendigen(BefehlsSender sender, String[] args) {
        return vorschlaege.vervollstaendigen(sender, args);
    }

    static String normalisiereTyp(String roh) {
        return EditTypen.normalisiereTyp(roh);
    }

    record Felder(String grund, VerstossStufe stufe, boolean stufeUngueltig, String stufeRoh,
                          Long dauerMillis, boolean dauerUngueltig, String dauerRoh, boolean perm,
                          boolean grundExplizit) {
    }

    private static String[] ohneErstes(String[] args) {
        if (args == null || args.length <= 1) {
            return new String[0];
        }
        return Arrays.copyOfRange(args, 1, args.length);
    }

    record IpZiel(String ip, CachedPlayer spieler) {
    }

    Optional<IpZiel> ipAufloesen(String eingabe) {
        if (eingabe == null || eingabe.isBlank() || eingabe.contains("/")) {
            return Optional.empty();
        }
        try {
            String direkt = IpBanRecord.kanonisieren(eingabe.trim());
            return Optional.of(new IpZiel(direkt, null));
        } catch (IllegalArgumentException e) {
            LOG.debug("IP-Direktauflösung fehlgeschlagen.", e);
        }
        Optional<CachedPlayer> ziel = zielAufloesen(eingabe.trim());
        if (ziel.isEmpty()) {
            return Optional.empty();
        }
        String ip = ziel.get().letzteIp();
        if (ip == null || ip.isBlank() || ip.equalsIgnoreCase("unbekannt")) {
            return Optional.empty();
        }
        try {
            return Optional.of(new IpZiel(IpBanRecord.kanonisieren(ip), ziel.get()));
        } catch (IllegalArgumentException e) {
            LOG.debug("Gespeicherte IP konnte nicht normalisiert werden.", e);
            return Optional.empty();
        }
    }
}

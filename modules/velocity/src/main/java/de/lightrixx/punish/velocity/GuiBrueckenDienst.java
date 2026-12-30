package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.model.VerstossStufe;
import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.model.HistoryEntry;
import de.lightrixx.punish.model.ReportRecord;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.service.HistoryService;
import de.lightrixx.punish.service.ReportService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.FreezeRepository;
import de.lightrixx.punish.storage.IpBanRepository;
import de.lightrixx.punish.storage.IpMuteRepository;
import de.lightrixx.punish.storage.IpTimeoutRepository;
import de.lightrixx.punish.storage.MuteRepository;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.storage.TimeoutRepository;
import de.lightrixx.punish.storage.VerstossRepository;
import de.lightrixx.punish.storage.WarnRepository;
import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.util.TimeParser;
import de.lightrixx.punish.util.ZeitFormat;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import de.lightrixx.punish.model.VerstossRecord;

public final class GuiBrueckenDienst {

    private static final int SEITEN_GROESSE = 45;
    /** Reserve für Sequenzrahmen, Signatur und GCM-Header im Plugin-Kanal. */
    static final int PAKET_RESERVE = 256;

    private final ProxyServer proxy;
    private volatile ModerationsDienst moderation;
    private volatile GuiBefehle befehle;
    private final Map<UUID, Sitzung> sitzungen = new java.util.LinkedHashMap<>();

    public void mitBefehlen(GuiBefehle befehle) {
        this.befehle = Objects.requireNonNull(befehle);
    }

    private record Sitzung(String id, java.lang.ref.WeakReference<Object> verbindung,
                            java.lang.ref.WeakReference<Object> transport,
                            Map<String, GuiBefehle.Revision> revisionen) {
    }

    private synchronized void anmelden(Player spieler, String id, Object transport) {
        if (sitzungen.size() >= 512) { sitzungen.remove(sitzungen.keySet().iterator().next()); }
        sitzungen.put(spieler.getUniqueId(), new Sitzung(id,
                new java.lang.ref.WeakReference<>(spieler.getCurrentServer().orElse(null)),
                new java.lang.ref.WeakReference<>(transport),
                new java.util.LinkedHashMap<>()));
    }

    private synchronized Sitzung sitzung(Protokoll.GuiAnfrage anfrage) {
        Sitzung sitzung = sitzungen.get(anfrage.absenderUuid());
        if (sitzung == null || !sitzung.id().equals(anfrage.filter())) { return null; }
        Object verbindung = sitzung.verbindung().get();
        return verbindung != null && proxy.getPlayer(anfrage.absenderUuid())
                .flatMap(Player::getCurrentServer).orElse(null) == verbindung ? sitzung : null;
    }


    public void mitModeration(ModerationsDienst moderation) {
        this.moderation = moderation;
    }
    private final Logger logger;
    private final Konfiguration config;
    private final PlayerCache playerCache;
    private final BanRepository banRepository;
    private final MuteRepository muteRepository;
    private final TimeoutRepository timeoutRepository;
    private volatile FreezeRepository freezeRepository;
    private final VerstossRepository verstossRepository;
    private final WarnRepository warnRepository;
    private final HistoryService historyService;
    private final ReportService reportService;
    private final de.lightrixx.punish.service.ProtectionService protectionService;

    @SuppressWarnings("checkstyle:parameternumber")
    public GuiBrueckenDienst(ProxyServer proxy, Logger logger, Konfiguration config,
                             PlayerCache playerCache,
                             BanRepository banRepository, MuteRepository muteRepository,
                             TimeoutRepository timeoutRepository, IpBanRepository ipBanRepository,
                             IpMuteRepository ipMuteRepository, IpTimeoutRepository ipTimeoutRepository,
                             VerstossRepository verstossRepository, WarnRepository warnRepository,
                             HistoryService historyService, ReportService reportService) {
        this(proxy, logger, config, playerCache, banRepository, muteRepository, timeoutRepository,
                ipBanRepository, ipMuteRepository, ipTimeoutRepository, verstossRepository, warnRepository,
                historyService, reportService, null);
    }

    @SuppressWarnings("checkstyle:parameternumber")
    public GuiBrueckenDienst(ProxyServer proxy, Logger logger, Konfiguration config,
                             PlayerCache playerCache,
                             BanRepository banRepository, MuteRepository muteRepository,
                             TimeoutRepository timeoutRepository, IpBanRepository ipBanRepository,
                             IpMuteRepository ipMuteRepository, IpTimeoutRepository ipTimeoutRepository,
                             VerstossRepository verstossRepository, WarnRepository warnRepository,
                             HistoryService historyService, ReportService reportService,
                             de.lightrixx.punish.service.ProtectionService protectionService) {
        this.proxy = Objects.requireNonNull(proxy, "Der Proxy darf nicht null sein.");
        this.logger = Objects.requireNonNull(logger, "Der Logger darf nicht null sein.");
        this.config = Objects.requireNonNull(config, "Die Konfiguration darf nicht null sein.");
        this.playerCache = Objects.requireNonNull(playerCache, "Der PlayerCache darf nicht null sein.");
        this.banRepository = Objects.requireNonNull(banRepository, "Das BanRepository darf nicht null sein.");
        this.muteRepository = Objects.requireNonNull(muteRepository, "Das MuteRepository darf nicht null sein.");
        this.timeoutRepository = Objects.requireNonNull(timeoutRepository, "Das TimeoutRepository darf nicht null sein.");
        this.verstossRepository = verstossRepository;
        this.warnRepository = warnRepository;
        this.historyService = historyService;
        this.reportService = reportService;
        this.protectionService = protectionService;
    }

    public void setFreezeRepository(FreezeRepository freezeRepository) {
        this.freezeRepository = freezeRepository;
    }

    public Protokoll.GuiAntwort beantworte(Protokoll.GuiAnfrage anfrage) {
        return beantworte(anfrage, () -> false);
    }

    public Protokoll.GuiAntwort beantworte(Protokoll.GuiAnfrage anfrage, BooleanSupplier gebunden) {
        return beantworte(anfrage, gebunden, this);
    }

    Protokoll.GuiAntwort beantworte(Protokoll.GuiAnfrage anfrage, BooleanSupplier gebunden, Object transport) {
        if (anfrage == null) {
            return new Protokoll.GuiAntwort(1L, false, "Leere Anfrage.", 1, 1, 0, List.of());
        }
        try {
            return switch (anfrage.typ()) {
                case Protokoll.GUI_ZENTRALE -> zentrale(anfrage, gebunden, transport);
                case Protokoll.GUI_AKTION -> aktion(anfrage, gebunden, transport);
                case Protokoll.GUI_STATUS -> status(anfrage);
                case Protokoll.GUI_HISTORY -> history(anfrage);
                case Protokoll.GUI_REPORTS -> reports(anfrage);
                case Protokoll.GUI_REPORT_INFO -> reportInfo(anfrage);
                case Protokoll.GUI_KATALOG -> katalog(anfrage);
                case Protokoll.GUI_DOSSIER -> dossier(anfrage);
                case Protokoll.GUI_RECHTE -> rechte(anfrage, transport);
                case Protokoll.GUI_FAELLE, Protokoll.GUI_FALL,
                        Protokoll.GUI_STRAFKATALOG, Protokoll.GUI_PRUEFUNG -> moderation(anfrage);
                default -> new Protokoll.GuiAntwort(anfrage.requestId(), false,
                        "Unbekannter GUI-Typ: " + anfrage.typ(), 1, 1, 0, List.of());
            };
        } catch (Exception e) {
            logger.warn("GUI-Anfrage {} fehlgeschlagen.", anfrage.typ(), e);
            if (Protokoll.GUI_STATUS.equals(anfrage.typ()) || Protokoll.GUI_DOSSIER.equals(anfrage.typ())) {
                return fehler(anfrage, "Daten unvollständig. Bitte neu laden.");
            }
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Fehler auf dem Proxy.", 1, 1, 0, List.of());
        }
    }

    private DialogProfile profile;
    private de.lightrixx.punish.storage.NoteRepository notizen;

    void mitDialogen(DialogProfile profile, de.lightrixx.punish.storage.NoteRepository notizen) {
        this.profile = profile;
        this.notizen = notizen;
    }

    private static boolean reportPasst(ReportRecord report, Protokoll.GuiAnfrage anfrage, ProxyServer proxy) {
        if (anfrage.extra().startsWith("ziel=")) {
            return report.zielName().equalsIgnoreCase(anfrage.extra().substring(5));
        }
        return switch (anfrage.extra()) {
            case "meine" -> report.status().name().equals("ANGENOMMEN")
                    && proxy.getPlayer(anfrage.absenderUuid()).map(Player::getUsername)
                            .filter(report.bearbeiter()::equalsIgnoreCase).isPresent();
            case "bearbeitung" -> report.status().name().equals("ANGENOMMEN");
            case "abgeschlossen" -> !report.istOffen();
            default -> true;
        };
    }

    private Protokoll.GuiAntwort zentrale(Protokoll.GuiAnfrage a, BooleanSupplier gebunden, Object transport) {
        var sitzung = sitzung(a);
        var spieler = proxy.getPlayer(a.absenderUuid()).orElse(null);
        if (sitzung == null || spieler == null || transport == null || sitzung.transport().get() != transport
                || !gebunden.getAsBoolean() || !VelocitySender.hatRecht(spieler, "punish.gui")) {
            return fehler(a, "Sitzung abgelaufen. Bitte erneut öffnen.");
        }
        var liste = new ArrayList<Protokoll.GuiZeile>();
        var id = a.absenderUuid();
        String extra = a.extra();
        String titel = a.ziel();
        String recht = switch (titel) {
            case "Fälle", "Fall" -> "punish.fall";
            case "Erstellen", "NOTIZ", "BEWEIS" -> "punish.fall.bearbeiten";
            case "Prüfungen" -> "punish.chatfilter.pruefung";
            case "Strafen" -> "punish.status";
            case "Notizen" -> "punish.note";
            default -> "punish.gui";
        };
        if (!VelocitySender.hatRecht(spieler, recht)) { return fehler(a, "Keine Berechtigung."); }
        switch (titel) {
            case "Statistiken", "Systemdiagnose", "Serverversionen", "Zweitaccounts" ->
                    liste.addAll(befehle.auskunft(spieler, titel, extra));
            case "Start" -> {
                // Java-Clients vor 1.21.6 verstehen keine Dialogpakete.
                if (spieler.getProtocolVersion().getProtocol() < 771) { return fehler(a, "Klassisch"); }
                if (profile != null) {
                    liste.add(new Protokoll.GuiZeile("PROFIL", profile.profil(id).kodiert(), "", "",
                            profile.vorhanden(id) ? "gespeichert" : ""));
                }
                if (VelocitySender.hatRecht(spieler, "punish.reports")) {
                    liste.add(new Protokoll.GuiZeile("REPORTS", String.valueOf(reportService.offene().size()), "", "", ""));
                }
                if (moderation != null && VelocitySender.hatRecht(spieler, "punish.chatfilter.pruefung")) {
                    long offen = moderation.pruefungen(null).stream()
                            .filter(p -> p.status() == ModerationsDienst.PruefStatus.OFFEN).count();
                    liste.add(new Protokoll.GuiZeile("FILTER", String.valueOf(offen), "", "", ""));
                }
            }
            case "Speichern" -> {
                if (profile == null) { return fehler(a, "Profilspeicher nicht verfügbar."); }
                profile.speichern(id, de.lightrixx.punish.net.DialogProfil.lesen(extra));
                titel = "Einstellungen gespeichert.";
            }
            case "Spieler", "Notizen" -> {
                var ziel = loeseZiel(extra);
                if (ziel.isEmpty()) { return fehler(a, "Spieler nicht gefunden."); }
                var z = ziel.get();
                if (titel.equals("Notizen")) {
                    for (var n : notizen.finden(z.uuid())) {
                        liste.add(new Protokoll.GuiZeile("NOTIZ", "#" + n.nummer() + " · " + n.ausfuehrer(),
                                formatZeitpunkt(n.erstelltAm()) + "\n" + n.text(), "", z.name()));
                    }
                } else {
                    liste.add(new Protokoll.GuiZeile("NAME", z.name(), "", "", ""));
                    if (VelocitySender.hatRecht(spieler, "punish.status")) {
                        schutzHinweis(liste, z.uuid(), z.name());
                        long jetzt = System.currentTimeMillis();
                        var auswahl = new Auswahl(a, z);
                        auswahl.strafen(new ArrayList<>(), jetzt);
                        int aktiv = auswahl.banns + auswahl.mutes + auswahl.timeouts + auswahl.freezes;
                        long warns = warnRepository.finden(z.uuid()).stream()
                                .filter(w -> w.istAktiv(jetzt, Math.max(0L, config.warnAblaufMillis()))).count();
                        int punkte = verstossRepository.finden(z.uuid()).stream().filter(e -> aktiv(e, jetzt))
                                .mapToInt(e -> config.verstossStufenPunkte(e.stufe())).sum();
                        liste.add(new Protokoll.GuiZeile("INFO", aktiv + " aktive Strafen",
                                warns + " Warnungen · " + punkte + " Punkte", "", ""));
                        if (VelocitySender.hatRecht(spieler, "punish.reports")) {
                            long offen = reportService.offene().stream().filter(r -> z.uuid().equals(r.zielUuid())).count();
                            liste.add(new Protokoll.GuiZeile("INFO", "Offene Reports", Long.toString(offen), "", ""));
                        }
                        if (z.zuletztGesehen() > 0) {
                            liste.add(new Protokoll.GuiZeile("INFO", "Zuletzt gesehen",
                                    formatZeitpunkt(z.zuletztGesehen()), "", ""));
                        }
                        titel = proxy.getPlayer(z.uuid()).flatMap(Player::getCurrentServer)
                                .map(s -> "Online · " + s.getServerInfo().getName()).orElse("Offline");
                    }
                }
            }
            case "Erstellen", "NOTIZ", "BEWEIS" -> {
                if (!VelocitySender.hatRecht(spieler, "punish.fall")) { return fehler(a, "Keine Berechtigung."); }
                String[] teile = extra.split(" ", 2);
                if (teile.length != 2 || teile[1].isBlank()) { return fehler(a, "Eingabe fehlt."); }
                if (titel.equals("Erstellen")) {
                    var z = loeseZiel(teile[0]);
                    if (z.isEmpty()) { return fehler(a, "Spieler nicht gefunden."); }
                    var f = moderation.erstellen(z.get().uuid(), z.get().name(), teile[1], spieler.getUsername());
                    titel = "Fall #" + f.id() + " erstellt.";
                } else {
                    if (moderation.fall(Long.parseLong(teile[0])).geschlossen()) {
                        return fehler(a, "Den Fall zuerst wieder öffnen.");
                    }
                    moderation.eintrag(Long.parseLong(teile[0]), spieler.getUsername(), titel, 0,
                            titel.equals("BEWEIS") ? ModerationsDienst.beweisLink(teile[1]) : teile[1]);
                    titel = "Eintrag gespeichert.";
                }
            }
            case "Fälle", "Fall" -> {
                var faelle = titel.equals("Fall") ? List.of(moderation.fall(Long.parseLong(extra))) : moderation.faelle(null);
                for (var f : faelle) {
                    if (!titel.equals("Fall") && f.geschlossen() != extra.equals("geschlossen")) { continue; }
                    liste.add(new Protokoll.GuiZeile("FALL", "#" + f.id() + " · " + f.name(),
                            f.titel(), "gui:fall:" + f.id(), f.name()));
                }
            }
            case "Prüfungen" -> {
                for (var p : moderation.pruefungen(null)) {
                    if (!extra.equals("alle") && !p.status().name().equals(extra)) { continue; }
                    String inhalt = config instanceof VelocityKonfiguration cfg && cfg.chatfilterKlartextUbertragen()
                            && !p.text().isBlank() ? p.text() : "Hash: " + p.hash();
                    liste.add(new Protokoll.GuiZeile("PRUEFUNG", "#" + p.id() + " · " + p.name(),
                            p.status() + " · " + p.quelle() + " · " + p.score() + "\n" + inhalt,
                            "chatfilter-pruefung info " + p.id(), p.name()));
                }
            }
            case "Strafen" -> {
                long jetzt = System.currentTimeMillis();
                switch (extra) {
                    case "Banns" -> banRepository.alle().stream().filter(r -> r.istAktiv(jetzt))
                            .forEach(r -> liste.add(new Protokoll.GuiZeile("STRAFE", r.spielerName(),
                                    r.grund() + " · " + r.scope().anzeige(), "", r.spielerName())));
                    case "Mutes" -> muteRepository.alle().stream().filter(r -> r.istAktiv(jetzt))
                            .forEach(r -> liste.add(new Protokoll.GuiZeile("STRAFE", r.spielerName(),
                                    r.grund() + " · " + r.scope().anzeige(), "", r.spielerName())));
                    case "Timeouts" -> timeoutRepository.alle().stream().filter(r -> r.istAktiv(jetzt))
                            .forEach(r -> liste.add(new Protokoll.GuiZeile("STRAFE", r.spielerName(),
                                    r.grund() + " · " + r.scope().anzeige(), "", r.spielerName())));
                    case "Freezes" -> freezeRepository.alle().stream().filter(r -> r.istAktiv(jetzt))
                            .forEach(r -> liste.add(new Protokoll.GuiZeile("STRAFE", r.spielerName(),
                                    r.grund() + " · " + r.scope().anzeige(), "", r.spielerName())));
                    default -> { return fehler(a, "Unbekannte Strafart."); }
                }
                liste.sort(java.util.Comparator.comparing(Protokoll.GuiZeile::titel));
                titel = extra;
            }
            default -> { return fehler(a, "Unbekannte Ansicht."); }
        }
        return paginieren(a, liste, titel);
    }

    private Protokoll.GuiAntwort rechte(Protokoll.GuiAnfrage anfrage, Object transport) {
        var spieler = anfrage.absenderUuid() == null ? Optional.<com.velocitypowered.api.proxy.Player>empty()
                : proxy.getPlayer(anfrage.absenderUuid());
        if (spieler.isEmpty() || !VelocitySender.hatRecht(spieler.get(), "punish.gui")) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Keine Berechtigung.", 1, 1, 0, List.of());
        }
        if (befehle != null) {
            if (!anfrage.filter().startsWith(Protokoll.GUI_VERSION + ":") || anfrage.filter().length() > 64) {
                String hinweis = "Bitte die PunishSystem-Bridge aktualisieren. Nutze bis dahin den Chatbefehl.";
                spieler.get().sendMessage(net.kyori.adventure.text.Component.text(hinweis));
                return fehler(anfrage, hinweis);
            }
            anmelden(spieler.get(), anfrage.filter(), transport);
        }
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        for (String knoten : List.of("punish.gui", "punish.ban", "punish.permabann", "punish.mute",
                "punish.kick", "punish.timeout", "punish.freeze", "punish.warn", "punish.verstoss",
                "punish.note", "punish.unmute", "punish.pardon", "punish.untimeout", "punish.unfreeze",
                "punish.allow-silent-syntax", "punish.alts", "punish.status", "punish.history", "punish.reports",
                "punish.fall", "punish.fall.bearbeiten", "punish.katalog", "punish.chatfilter.pruefung",
                "punish.stats", "punish.version", "punish.diagnostics", "punish.reload", "punish.update",
                "punish.templates", "punish.chatfilter.pruefung.bearbeiten")) {
            if (VelocitySender.hatRecht(spieler.get(), knoten)) {
                zeilen.add(new Protokoll.GuiZeile("RECHT", knoten, "", "", ""));
            }
        }
        return new Protokoll.GuiAntwort(anfrage.requestId(), true, befehle == null ? "" : anfrage.filter(),
                1, 1, zeilen.size(), zeilen);
    }

    private static Protokoll.GuiAntwort fehler(Protokoll.GuiAnfrage anfrage, String text) {
        return new Protokoll.GuiAntwort(anfrage.requestId(), false, text, 1, 1, 0, List.of());
    }

    private Protokoll.GuiAntwort aktion(Protokoll.GuiAnfrage anfrage, BooleanSupplier gebunden, Object transport) {
        var sitzung = sitzung(anfrage);
        var spieler = proxy.getPlayer(anfrage.absenderUuid()).orElse(null);
        if (befehle == null || sitzung == null || transport == null || sitzung.transport().get() != transport
                || !gebunden.getAsBoolean() || !VelocitySender.hatRecht(spieler, "punish.gui")) {
            return fehler(anfrage, "Menü abgelaufen. Bitte neu öffnen und die Bridge-Version prüfen.");
        }
        String zeile = anfrage.extra();
        if (zeile.length() > Protokoll.MAX_GUI_BEFEHL) {
            return fehler(anfrage, "Befehl zu lang (maximal 500 Zeichen).");
        }
        if (Protokoll.GUI_VORSCHAU.equals(anfrage.ziel())) {
            if (!GuiBefehle.aufhebung(zeile) || zeile.startsWith("verstoss ")
                    || !VelocitySender.hatRecht(spieler, "punish." + zeile.split(" ")[0])) {
                return fehler(anfrage, "Aufhebung nicht erlaubt.");
            }
            var ziel = loeseZiel(zeile.split(" ")[1]);
            if (ziel.isEmpty()) { return fehler(anfrage, "Spieler nicht gefunden."); }
            var auswahl = new Auswahl(anfrage, ziel.get());
            auswahl.strafen(new ArrayList<>(), System.currentTimeMillis());
            return auswahl.vorschau(zeile);
        }
        GuiBefehle.Revision revision = null;
        if (GuiBefehle.aufhebung(zeile)) {
            synchronized (sitzung) {
                revision = sitzung.revisionen().remove(anfrage.ziel());
            }
            if (revision == null) { return fehler(anfrage, "Auswahl abgelaufen. Bitte neu laden."); }
        }
        BooleanSupplier aktuell = () -> gebunden.getAsBoolean() && sitzung(anfrage) == sitzung
                && proxy.getPlayer(anfrage.absenderUuid()).orElse(null) == spieler && punktePassen(anfrage);
        var ergebnis = befehle.ausfuehren(spieler, zeile, revision, banRepository.ioExecutor(), aktuell, moderation);
        return switch (ergebnis) {
            case ERFOLG -> new Protokoll.GuiAntwort(anfrage.requestId(), true, "Änderung bestätigt.",
                    1, 1, 0, List.of());
            case VERAENDERT -> fehler(anfrage, "Eintrag geändert oder abgelaufen. Bitte neu laden.");
            case ABGELEHNT -> fehler(anfrage, "Aktion abgelehnt. Bitte Rechte und Auswahl prüfen.");
            case UNKLAR -> fehler(anfrage, "Ergebnis offen. Vor einem neuen Versuch den Stand prüfen.");
        };
    }

    private boolean punktePassen(Protokoll.GuiAnfrage anfrage) {
        if (!anfrage.extra().startsWith("verstoss add ")) { return true; }
        String level = anfrage.extra().replaceFirst(" -s$", "");
        int beginn = level.lastIndexOf(" level=");
        if (beginn < 0 || level.substring(0, beginn).toLowerCase(java.util.Locale.ROOT).contains(" level=")) {
            return false;
        }
        return VerstossStufe.parse(level.substring(beginn + 7))
                .map(stufe -> String.valueOf(config.verstossStufenPunkte(stufe)).equals(anfrage.ziel()))
                .orElse(false);
    }

    private Optional<CachedPlayer> loeseZiel(String ziel) {
        if (ziel == null || ziel.isBlank()) {
            return Optional.empty();
        }
        String name = ziel.trim();
        try {
            Optional<CachedPlayer> direkt = playerCache.findenNachName(name);
            if (direkt.isPresent()) {
                return direkt;
            }
        } catch (Exception e) {
            logger.debug("GUI-Ziel Cache-Lookup fehlgeschlagen.", e);
        }
        try {
            Optional<CachedPlayer> extern = playerCache.findeExternOffline(name);
            if (extern.isPresent()) {
                return extern;
            }
        } catch (Exception e) {
            logger.debug("GUI-Ziel Extern-Lookup fehlgeschlagen.", e);
        }
        return Optional.empty();
    }

    private ProtectionService.SchutzErgebnis schutzStatus(UUID zielUuid) {
        if (protectionService == null || zielUuid == null) {
            return ProtectionService.SchutzErgebnis.NICHT_GESCHUETZT;
        }
        try {
            return protectionService.pruefeSchutz(zielUuid);
        } catch (Exception e) {
            return ProtectionService.SchutzErgebnis.UNSICHER;
        }
    }

    private void schutzHinweis(List<Protokoll.GuiZeile> zeilen, UUID zielUuid, String name) {
        ProtectionService.SchutzErgebnis status = schutzStatus(zielUuid);
        if (status == ProtectionService.SchutzErgebnis.GESCHUETZT) {
            zeilen.add(new Protokoll.GuiZeile("INFO", "Geschützt",
                    "Durch punish.ignore geschützt. Ansicht sichtbar, Strafaktionen gesperrt.", "", name));
        } else if (status == ProtectionService.SchutzErgebnis.UNSICHER) {
            boolean failClosed;
            try {
                failClosed = protectionService.istFailClosed();
            } catch (Exception e) {
                failClosed = true;
            }
            zeilen.add(new Protokoll.GuiZeile("INFO", "Schutzstatus ungeklärt",
                    failClosed
                            ? "Ansicht sichtbar, Strafaktionen aus Sicherheit gesperrt."
                            : "Ansicht sichtbar, Strafaktionen laut schutz.fail-closed: false erlaubt.",
                    "", name));
        }
    }

    private boolean aktiv(VerstossRecord v, long jetzt) {
        return v != null && v.istAktiv(jetzt, config.verstossStufenDauerMillis(v.stufe()));
    }

    private String verstossAblauf(VerstossRecord v) {
        long dauer = config.verstossStufenDauerMillis(v.stufe());
        return dauer <= 0 || dauer > Long.MAX_VALUE - v.erstelltAm()
                ? "Permanent" : formatZeitpunkt(v.erstelltAm() + dauer);
    }

    /** Nur die sichtbare Seite erhält einmalige Referenzen. Alte Bridges bekommen
     * keine direkt ausführbaren Aufhebungsbefehle. */
    private final class Auswahl {
        private final Protokoll.GuiAnfrage anfrage;
        private final CachedPlayer ziel;
        private final Map<Protokoll.GuiZeile, GuiBefehle.Revision> eintraege = new java.util.IdentityHashMap<>();
        private int banns;
        private int mutes;
        private int timeouts;
        private int freezes;

        Auswahl(Protokoll.GuiAnfrage anfrage, CachedPlayer ziel) {
            this.anfrage = anfrage;
            this.ziel = ziel;
        }

        void merke(List<Protokoll.GuiZeile> liste, String typ, String titel, String details, String befehl,
                   BooleanSupplier unveraendert) {
            var zeile = new Protokoll.GuiZeile(typ, titel, details, "", ziel.name());
            liste.add(zeile);
            eintraege.put(zeile, new GuiBefehle.Revision(ziel.uuid(), befehl, unveraendert));
        }

        Protokoll.GuiAntwort vorschau(String befehl) {
            for (var eintrag : eintraege.entrySet()) {
                var revision = eintrag.getValue();
                if (revision.zeile().equalsIgnoreCase(befehl.replaceFirst(" -s$", ""))) {
                    var zeile = binde(eintrag.getKey(), new GuiBefehle.Revision(ziel.uuid(), befehl,
                            revision.unveraendert()));
                    return new Protokoll.GuiAntwort(anfrage.requestId(), true, "", 1, 1, 1, List.of(zeile));
                }
            }
            return fehler(anfrage, "Keine aktive Strafe in diesem Scope.");
        }

        Protokoll.GuiAntwort seite(List<Protokoll.GuiZeile> liste, String kopf) {
            // Die spätere Tokenlänge bereits bei der Berechnung des Paketbudgets einplanen.
            var platzhalter = new java.util.IdentityHashMap<Protokoll.GuiZeile, GuiBefehle.Revision>();
            List<Protokoll.GuiZeile> quelle = liste.stream().map(z -> {
                var revision = eintraege.get(z);
                if (revision == null) { return z; }
                var vorlage = new Protokoll.GuiZeile(z.typ(), z.titel(), z.details(),
                        "gui:aufheben:" + "0".repeat(36), revision.zeile());
                platzhalter.put(vorlage, revision);
                return vorlage;
            }).toList();
            var seite = paginieren(anfrage, quelle, kopf);
            return new Protokoll.GuiAntwort(anfrage.requestId(), true, kopf, seite.seite(), seite.seiten(),
                    seite.gesamt(), seite.eintraege().stream().map(z -> platzhalter.containsKey(z)
                            ? binde(z, platzhalter.get(z)) : z).toList());
        }

        private Protokoll.GuiZeile binde(Protokoll.GuiZeile z, GuiBefehle.Revision revision) {
            var sitzung = sitzung(anfrage);
            if (sitzung == null) {
                return new Protokoll.GuiZeile(z.typ(), z.titel(), z.details()
                        + "\nZum Aufheben Menü neu öffnen oder Bridge aktualisieren.", "", ziel.name());
            }
            String id = UUID.randomUUID().toString();
            synchronized (sitzung) {
                var map = sitzung.revisionen();
                if (map.size() >= 128) { map.remove(map.keySet().iterator().next()); }
                map.put(id, revision);
            }
            return new Protokoll.GuiZeile(z.typ(), z.titel(), z.details(), "gui:aufheben:" + id, revision.zeile());
        }

        void strafen(List<Protokoll.GuiZeile> zeilen, long jetzt) {
            UUID uuid = ziel.uuid();
            String name = ziel.name();
            for (var r : banRepository.alleFuer(uuid)) {
                if (r != null && r.istAktiv(jetzt)) {
                    banns++;
                    merke(zeilen, "BAN", "Bann [" + r.scope().anzeige() + "]",
                            "Grund: " + r.grund() + "\nVon: " + r.ausfuehrer()
                                    + "\nSeit: " + formatZeitpunkt(r.erstelltAm())
                                    + "\nAblauf: " + formatAblauf(r.ablaufAm()),
                            "pardon " + name + " " + r.scope().alsFlag(),
                            () -> r.istAktiv(System.currentTimeMillis())
                                    && banRepository.finden(uuid, r.scope()).filter(r::equals).isPresent());
                }
            }
            for (var r : muteRepository.alleFuer(uuid)) {
                if (r != null && r.istAktiv(jetzt)) {
                    mutes++;
                    merke(zeilen, "MUTE", "Mute [" + r.scope().anzeige() + "]",
                            "Grund: " + r.grund() + "\nVon: " + r.ausfuehrer()
                                    + "\nSeit: " + formatZeitpunkt(r.erstelltAm())
                                    + "\nAblauf: " + formatAblauf(r.ablaufAm()),
                            "unmute " + name + " " + r.scope().alsFlag(),
                            () -> r.istAktiv(System.currentTimeMillis())
                                    && muteRepository.finden(uuid, r.scope()).filter(r::equals).isPresent());
                }
            }
            for (var r : timeoutRepository.alleFuer(uuid)) {
                if (r != null && r.istAktiv(jetzt)) {
                    timeouts++;
                    merke(zeilen, "TIMEOUT", "Timeout [" + r.scope().anzeige() + "]",
                            "Grund: " + r.grund() + "\nVon: " + r.ausfuehrer()
                                    + "\nSeit: " + formatZeitpunkt(r.erstelltAm())
                                    + "\nAblauf: " + formatAblauf(r.ablaufAm()),
                            "untimeout " + name + " " + r.scope().alsFlag(),
                            () -> r.istAktiv(System.currentTimeMillis())
                                    && timeoutRepository.finden(uuid, r.scope()).filter(r::equals).isPresent());
                }
            }
            if (freezeRepository == null) { return; }
            for (var r : freezeRepository.alleFuer(uuid)) {
                if (r != null && r.istAktiv(jetzt)) {
                    freezes++;
                    merke(zeilen, "FREEZE", "Freeze [" + r.scope().anzeige() + "]",
                            "Grund: " + r.grund() + "\nVon: " + r.ausfuehrer()
                                    + "\nSeit: " + formatZeitpunkt(r.erstelltAm())
                                    + "\nAblauf: " + formatAblauf(r.ablaufAm()),
                            "unfreeze " + name + " " + r.scope().alsFlag(),
                            () -> r.istAktiv(System.currentTimeMillis())
                                    && freezeRepository.finden(uuid, r.scope()).filter(r::equals).isPresent());
                }
            }
        }
    }

    private Protokoll.GuiAntwort status(Protokoll.GuiAnfrage anfrage) {
        Optional<CachedPlayer> ziel = loeseZiel(anfrage.ziel());
        if (ziel.isEmpty()) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Spieler nicht gefunden: " + anfrage.ziel(), 1, 1, 0, List.of());
        }
        UUID uuid = ziel.get().uuid();
        String name = ziel.get().name();
        long jetzt = System.currentTimeMillis();
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        schutzHinweis(zeilen, uuid, name);

        var auswahl = new Auswahl(anfrage, ziel.get());
        auswahl.strafen(zeilen, jetzt);
        if (verstossRepository != null) {
            for (var verstoss : verstossRepository.finden(uuid)) {
                if (aktiv(verstoss, jetzt)) {
                    auswahl.merke(zeilen, "VERSTOSS",
                            "Verstoß #" + verstoss.nummer()
                                    + (verstoss.stufe() == null ? ""
                                            : " [" + verstoss.stufe().schluessel() + "]"),
                            "Grund: " + verstoss.grund() + "\nVon: " + verstoss.ausfuehrer()
                                    + "\nAm: " + formatZeitpunkt(verstoss.erstelltAm())
                                    + "\nPunkte: " + config.verstossStufenPunkte(verstoss.stufe())
                                    + "\nAblauf: " + verstossAblauf(verstoss),
                            "verstoss remove " + name + " " + verstoss.nummer(),
                            () -> verstossRepository.finden(uuid).stream().anyMatch(v ->
                                    verstoss.equals(v) && aktiv(v, System.currentTimeMillis())));
                }
            }
        }
        if (warnRepository != null) {
            long warnAblauf = Math.max(0L, config.warnAblaufMillis());
            for (var warn : warnRepository.finden(uuid)) {
                if (warn != null && warn.istAktiv(jetzt, warnAblauf)) {
                    zeilen.add(new Protokoll.GuiZeile("WARN",
                            "Warnung #" + warn.nummer(),
                            "Grund: " + warn.grund() + "\nVon: " + warn.ausfuehrer()
                                    + "\nAm: " + formatZeitpunkt(warn.erstelltAm()),
                            "", name));
                }
            }
        }
        zeilen.sort(Comparator.comparing(
                        (Protokoll.GuiZeile z) -> Objects.requireNonNull(z, "GuiZeile").typ())
                .thenComparing((Protokoll.GuiZeile z) -> Objects.requireNonNull(z, "GuiZeile").titel()));
        return auswahl.seite(zeilen, "Status für " + name);
    }

    private Protokoll.GuiAntwort history(Protokoll.GuiAnfrage anfrage) {
        if (historyService == null) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "History-Service fehlt.", 1, 1, 0, List.of());
        }
        Optional<CachedPlayer> ziel = loeseZiel(anfrage.ziel());
        if (ziel.isEmpty()) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Spieler nicht gefunden: " + anfrage.ziel(), 1, 1, 0, List.of());
        }
        List<HistoryEntry> verlauf;
        try {
            verlauf = historyService.findeSpielerHistory(ziel.get().uuid(), 500);
        } catch (Exception e) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "History konnte nicht geladen werden.", 1, 1, 0, List.of());
        }
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        String name = ziel.get().name();
        schutzHinweis(zeilen, ziel.get().uuid(), name);
        for (HistoryEntry eintrag : verlauf) {
            if (eintrag == null) {
                continue;
            }
            String aktion = klickFuerHistory(eintrag);
            zeilen.add(new Protokoll.GuiZeile("HISTORY",
                    eintrag.typ().anzeigename() + " [" + eintrag.scope() + "]",
                    "Ziel: " + eintrag.ziel() + "\nGrund: " + eintrag.grund()
                            + "\nVon: " + eintrag.ausfuehrer() + "\nAm: " + formatZeitpunkt(eintrag.zeitstempel()),
                    aktion, name));
        }
        return paginieren(anfrage, zeilen, "History für " + name);
    }

    private String klickFuerHistory(HistoryEntry eintrag) {
        // Ein Verlaufseintrag ist keine aktuelle Strafrevision.
        return eintrag.istEffektivAktiv(System.currentTimeMillis()) ? "gui:status" : "";
    }

    private Protokoll.GuiAntwort reports(Protokoll.GuiAnfrage anfrage) {
        if (reportService == null) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Report-Service fehlt.", 1, 1, 0, List.of());
        }
        boolean nurOffen = !"abgeschlossen".equals(anfrage.extra()) && !"alle".equalsIgnoreCase(anfrage.extra())
                && !"all".equalsIgnoreCase(anfrage.extra())
                && !"all".equalsIgnoreCase(anfrage.filter());
        List<ReportRecord> liste;
        try {
            liste = nurOffen ? reportService.offene() : reportService.alle();
        } catch (Exception e) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Reports konnten nicht geladen werden.", 1, 1, 0, List.of());
        }
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        for (ReportRecord report : liste) {
            if (report == null) {
                continue;
            }
            if (!reportPasst(report, anfrage, proxy)) { continue; }
            zeilen.add(new Protokoll.GuiZeile("REPORT",
                    "#" + report.id() + " " + report.zielName() + " (" + report.status().name() + ")",
                    "Grund: " + report.grund() + "\nVon: " + report.reporterName()
                            + "\nServer: " + report.server() + "\nAm: " + formatZeitpunkt(report.erstelltAm()),
                    "reports info " + report.id(), String.valueOf(report.id())));
        }
        return paginieren(anfrage, zeilen, nurOffen ? "Offene Reports" : "Alle Reports");
    }

    private Protokoll.GuiAntwort reportInfo(Protokoll.GuiAnfrage anfrage) {
        if (reportService == null) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Report-Service fehlt.", 1, 1, 0, List.of());
        }
        long id;
        try {
            String roh = anfrage.extra().trim();
            if (roh.startsWith("#")) {
                roh = roh.substring(1);
            }
            id = Long.parseLong(roh);
        } catch (Exception e) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Ungültige Report-ID: " + anfrage.extra(), 1, 1, 0, List.of());
        }
        Optional<ReportRecord> gefunden;
        try {
            gefunden = reportService.findenNachId(id);
        } catch (Exception e) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Report konnte nicht geladen werden.", 1, 1, 0, List.of());
        }
        if (gefunden.isEmpty()) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Report #" + id + " existiert nicht.", 1, 1, 0, List.of());
        }
        var zeilen = reportZeilen(gefunden.get());
        return new Protokoll.GuiAntwort(anfrage.requestId(), true, "Report #" + id, 1, 1, zeilen.size(), zeilen);
    }

    private static List<Protokoll.GuiZeile> reportZeilen(ReportRecord report) {
        String reportId = String.valueOf(report.id());
        String details = "Grund: " + report.grund() + "\nVon: " + report.reporterName()
                + "\nServer: " + report.server() + "\nStatus: " + report.status().name();
        if (!report.bearbeiter().isBlank()) {
            details += "\nBearbeitet von: " + report.bearbeiter();
        }
        if (!report.closeGrund().isBlank()) {
            details += "\nBegründung: " + report.closeGrund();
        }
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        zeilen.add(new Protokoll.GuiZeile("REPORT", "#" + reportId + " " + report.zielName(),
                details, "", reportId));
        if (report.istOffen()) {
            boolean uebernommen = !report.bearbeiter().isBlank()
                    && report.status() == de.lightrixx.punish.model.ReportStatus.ANGENOMMEN;
            zeilen.add(new Protokoll.GuiZeile("REPORT_AKTION", uebernommen ? "Übernommen" : "Annehmen",
                    uebernommen ? report.bearbeiter() : "Report #" + reportId + " annehmen.",
                    uebernommen ? "" : "reports accept " + reportId, reportId));
            zeilen.add(new Protokoll.GuiZeile("REPORT_AKTION", "Ablehnen",
                    "Report #" + reportId + " ablehnen.", "reports deny " + reportId, reportId));
            zeilen.add(new Protokoll.GuiZeile("REPORT_AKTION", "Erledigt",
                    "Report #" + reportId + " schließen.", "reports close " + reportId, reportId));
        }
        return zeilen;
    }

    private boolean dauerPasst(String befehl, String dauer) {
        long maximum = switch (befehl) {
            case "ban" -> config.banMaxMinuten();
            case "mute" -> config.muteMaxMinuten();
            case "timeout" -> config.timeoutMaxMinuten();
            case "freeze" -> config.freezeMaxMinuten();
            default -> -1;
        };
        if (maximum < 0) { return true; }
        return switch (new TimeParser().parsen(dauer)) {
            case ParseResult.Geltzeit(long millis) -> millis <= maximum * 60_000L
                    && (!befehl.equals("ban") || millis >= config.banMinMinuten() * 60_000L);
            case ParseResult.Permanent() -> befehl.equals("freeze");
            default -> false;
        };
    }

    private Protokoll.GuiAntwort katalog(Protokoll.GuiAnfrage anfrage) {
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        String befehl = anfrage.extra() == null ? "" : anfrage.extra().trim();
        boolean gefiltert = !befehl.isBlank();
        for (String grund : gefiltert ? config.grundListe(befehl) : config.tabGrundListe()) {
            if (grund != null && !grund.isBlank()) {
                if (grund.trim().length() > 200) { return fehler(anfrage, "Grund im Katalog zu lang."); }
                zeilen.add(new Protokoll.GuiZeile("GRUND", grund.trim(), "", "", ""));
            }
        }
        for (String dauer : gefiltert ? config.dauerListe(befehl) : config.tabDauerListe()) {
            if (dauer != null && !dauer.isBlank() && dauerPasst(befehl, dauer)) {
                zeilen.add(new Protokoll.GuiZeile("DAUER", dauer.trim(), "", "", ""));
            }
        }
        if (gefiltert) {
            for (var vorlage : config.vorlagenFuer(befehl).entrySet()) {
                if (!vorlage.getKey().isBlank() && !vorlage.getValue().isBlank()
                        && dauerPasst(befehl, vorlage.getValue())) {
                    zeilen.add(new Protokoll.GuiZeile("VORLAGE",
                            vorlage.getKey().trim(), vorlage.getValue().trim(), "", ""));
                }
            }
        }
        for (var stufe : VerstossStufe.values()) {
            zeilen.add(new Protokoll.GuiZeile("STUFE", stufe.schluessel(),
                    String.valueOf(config.verstossStufenPunkte(stufe)), "", ""));
        }
        var server = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        server.addAll(config.bekannteServer());
        for (var registered : proxy.getAllServers()) {
            server.add(registered.getServerInfo().getName());
        }
        for (String name : server) {
            if (!name.isBlank()) { zeilen.add(new Protokoll.GuiZeile("SERVER", name, "", "", "")); }
        }
        return paginieren(anfrage, zeilen, "Katalog " + zeilen.hashCode());
    }

    static Protokoll.GuiAntwort katalogSeite(Protokoll.GuiAnfrage anfrage,
                                             java.util.List<Protokoll.GuiZeile> alle) {
        java.util.List<Protokoll.GuiZeile> quelle = alle == null ? java.util.List.of() : alle;
        // Die Bridge zeigt nur die Slots 0–44 einer 54er-Inventur.
        return paginieren(anfrage, quelle, "Katalog");
    }

    private Protokoll.GuiAntwort dossier(Protokoll.GuiAnfrage anfrage) {
        Optional<CachedPlayer> ziel = loeseZiel(anfrage.ziel());
        if (ziel.isEmpty()) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false,
                    "Spieler nicht gefunden: " + anfrage.ziel(), 1, 1, 0, List.of());
        }
        UUID uuid = ziel.get().uuid();
        String name = ziel.get().name();
        long jetzt = System.currentTimeMillis();
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        schutzHinweis(zeilen, uuid, name);

        var auswahl = new Auswahl(anfrage, ziel.get());
        auswahl.strafen(zeilen, jetzt);
        int verstoesse = 0;
        int warns = 0;
        long warnAblauf = Math.max(0L, config.warnAblaufMillis());
        if (verstossRepository != null) {
            for (var verstoss : verstossRepository.finden(uuid)) {
                if (aktiv(verstoss, jetzt)) {
                    verstoesse++;
                }
            }
        }
        if (warnRepository != null) {
            for (var warn : warnRepository.finden(uuid)) {
                if (warn == null) {
                    continue;
                }
                boolean abgelaufen = !warn.istAktiv(jetzt, warnAblauf);
                if (!abgelaufen) {
                    warns++;
                }
                zeilen.add(new Protokoll.GuiZeile("WARN",
                        "Warnung #" + warn.nummer() + (abgelaufen ? " (abgelaufen)" : ""),
                        "Grund: " + warn.grund() + "\nVon: " + warn.ausfuehrer()
                                + "\nAm: " + formatZeitpunkt(warn.erstelltAm()),
                        "", name));
            }
        }

        int offeneReports = 0;
        if (reportService != null) {
            for (ReportRecord report : reportService.alle()) {
                if (report == null || !uuid.equals(report.zielUuid()) || !report.istOffen()) {
                    continue;
                }
                offeneReports++;
                zeilen.add(new Protokoll.GuiZeile("REPORT",
                        "Report #" + report.id() + " (" + report.status().name() + ")",
                        "Von: " + report.reporterName() + "\nGrund: " + report.grund()
                                + "\nServer: " + report.server()
                                + "\nAm: " + formatZeitpunkt(report.erstelltAm()),
                        "reports info " + report.id(), name));
            }
        }

        List<Protokoll.GuiZeile> kopf = new ArrayList<>();
        kopf.add(new Protokoll.GuiZeile("DOSSIER_STATUS", "Spielerakte " + name,
                "UUID: " + uuid
                        + "\nAktiv: Bans " + auswahl.banns + ", Mutes " + auswahl.mutes
                        + ", Timeouts " + auswahl.timeouts + ", Freezes " + auswahl.freezes
                        + "\nVerstöße: " + verstoesse + " | Warns: " + warns
                        + " | Offene Reports: " + offeneReports,
                "", name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Bannen",
                "Öffnet die GUI-Auswahl für einen Bann.", "gui:ban", name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Muten",
                "Öffnet die GUI-Auswahl für einen Mute.", "gui:mute", name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Verwarnen",
                "Öffnet die GUI-Auswahl für eine Verwarnung.", "gui:warn", name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Kicken",
                "Öffnet die GUI-Auswahl für einen Kick.", "gui:kick", name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Strafen",
                "Zeigt alle aktiven Strafen.", "punish-status " + name, name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Verlauf",
                "Öffnet den Verlauf dieses Spielers.", "punish-history " + name, name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Notizen",
                "Zeigt Notizen im Chat.", "punish-note list " + name, name));
        kopf.add(new Protokoll.GuiZeile("DOSSIER_AKTION", "Reports",
                "Öffnet die offene Report-Liste.", "reports", name));

        if (historyService != null) {
            List<HistoryEntry> verlauf = historyService.findeSpielerHistory(uuid, 10);
            for (HistoryEntry eintrag : verlauf) {
                if (eintrag == null) {
                    continue;
                }
                String aktion = klickFuerHistory(eintrag);
                zeilen.add(new Protokoll.GuiZeile("HISTORY",
                        eintrag.typ().anzeigename() + " [" + eintrag.scope() + "]",
                        "Grund: " + eintrag.grund() + "\nVon: " + eintrag.ausfuehrer()
                                + "\nAm: " + formatZeitpunkt(eintrag.zeitstempel()),
                        aktion, name));
            }
        }

        List<Protokoll.GuiZeile> alle = new ArrayList<>(kopf);
        if (moderation != null) {
            var absender = anfrage.absenderUuid() == null ? Optional.<com.velocitypowered.api.proxy.Player>empty()
                    : proxy.getPlayer(anfrage.absenderUuid());
            if (absender.isPresent()) {
                for (var angebot : List.of(new String[]{"punish.fall", "Moderationsfälle", "gui:faelle"},
                        new String[]{"punish.katalog", "Strafkatalog", "gui:katalog"},
                        new String[]{"punish.chatfilter.pruefung", "Chatfilter-Prüfung", "gui:pruefung"})) {
                    if (VelocitySender.hatRecht(absender.get(), angebot[0])) {
                        alle.add(new Protokoll.GuiZeile("DOSSIER_AKTION", angebot[1],
                                "Öffnet " + angebot[1] + " für " + name + ".", angebot[2], name));
                    }
                }
            }
        }
        alle.addAll(zeilen);
        return auswahl.seite(alle, "Dossier für " + name);
    }

    private static Protokoll.GuiAntwort paginieren(Protokoll.GuiAnfrage anfrage,
                                                   List<Protokoll.GuiZeile> alle, String kopf) {
        List<Integer> anfaenge = new ArrayList<>(List.of(0));
        try {
            int kopfBytes = Protokoll.guiAntwort(new Protokoll.GuiAntwort(
                    anfrage.requestId(), true, kopf, 1, 1, alle.size(), List.of())).length;
            int budget = Math.max(1, Protokoll.MAX_PLUGIN_PAKET - PAKET_RESERVE);
            int bytes = kopfBytes;
            int zeilen = 0;
            var puffer = new java.io.ByteArrayOutputStream();
            try (var ausgabe = new java.io.DataOutputStream(puffer)) {
                for (int i = 0; i < alle.size(); i++) {
                    puffer.reset();
                    Protokoll.schreibeGuiZeile(ausgabe, alle.get(i));
                    int groesse = puffer.size();
                    // Lange Gründe und mehrbyteige Zeichen müssen auch nach dem
                    // Tunnelrahmen (Sequenz, Signatur, GCM) in den Kanal passen.
                    if (zeilen >= SEITEN_GROESSE || bytes + groesse > budget) {
                        anfaenge.add(i);
                        bytes = kopfBytes;
                        zeilen = 0;
                    }
                    bytes += groesse;
                    zeilen++;
                }
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("GUI-Seiten konnten nicht kodiert werden.", e);
        }
        int seiten = anfaenge.size();
        int seite = Math.min(Math.max(1, anfrage.seite()), seiten);
        int von = anfaenge.get(seite - 1);
        int bis = seite < seiten ? anfaenge.get(seite) : alle.size();
        return new Protokoll.GuiAntwort(anfrage.requestId(), true, kopf, seite, seiten, alle.size(),
                List.copyOf(alle.subList(von, bis)));
    }

    private Protokoll.GuiAntwort moderation(Protokoll.GuiAnfrage anfrage) {
        var absender = anfrage.absenderUuid() == null ? Optional.<com.velocitypowered.api.proxy.Player>empty()
                : proxy.getPlayer(anfrage.absenderUuid());
        String recht = switch (anfrage.typ()) {
            case Protokoll.GUI_STRAFKATALOG -> "punish.katalog";
            case Protokoll.GUI_PRUEFUNG -> "punish.chatfilter.pruefung";
            default -> "punish.fall";
        };
        if (moderation == null || absender.isEmpty() || !VelocitySender.hatRecht(absender.get(), "punish.gui")
                || !VelocitySender.hatRecht(absender.get(), recht)) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false, "Ansicht nicht verfügbar oder keine Berechtigung.",
                    1, 1, 0, List.of());
        }
        var ziel = loeseZiel(anfrage.ziel());
        if (ziel.isEmpty()) {
            return new Protokoll.GuiAntwort(anfrage.requestId(), false, "Spieler nicht gefunden.", 1, 1, 0, List.of());
        }
        UUID uuid = ziel.get().uuid();
        String name = ziel.get().name();
        List<Protokoll.GuiZeile> zeilen = new ArrayList<>();
        String kopf;
        switch (anfrage.typ()) {
            case Protokoll.GUI_FAELLE -> {
                kopf = "Moderationsfälle";
                for (var f : moderation.faelle(uuid)) {
                    zeilen.add(new Protokoll.GuiZeile("FALL", "Fall #" + f.id() + " · " + f.titel(),
                            (f.geschlossen() ? "Geschlossen" : "Offen") + "\nErstellt: " + formatZeitpunkt(f.erstellt())
                                    + "\nEinträge: " + f.eintraege().size(), "gui:fall:" + f.id(), name));
                }
            }
            case Protokoll.GUI_FALL -> {
                var f = moderation.fall(Long.parseLong(anfrage.extra()));
                if (!f.uuid().equals(uuid)) {
                    throw new IllegalArgumentException("Fall gehört nicht zu diesem Spieler.");
                }
                kopf = "Fall #" + f.id();
                zeilen.add(new Protokoll.GuiZeile("INFO", f.titel(), f.geschlossen() ? "Geschlossen" : "Offen", "", name));
                for (var e : f.eintraege()) {
                    zeilen.add(new Protokoll.GuiZeile(e.typ(), e.typ() + " · " + e.autor(),
                            formatZeitpunkt(e.zeit()) + "\n" + e.text(), "", name));
                }
                if (VelocitySender.hatRecht(absender.get(), "punish.fall.bearbeiten")) {
                    zeilen.add(new Protokoll.GuiZeile("AKTION", f.geschlossen() ? "Wieder öffnen" : "Fall schließen", "",
                            "punish-fall " + (f.geschlossen() ? "reopen " : "close ") + f.id(), name));
                }
            }
            case Protokoll.GUI_STRAFKATALOG -> {
                kopf = "Strafkatalog";
                if (config instanceof VelocityKonfiguration velocity) {
                    var regeln = Strafkatalog.lesen(velocity.moderationsAbschnitt("strafkatalog"));
                    for (var r : regeln.values().stream().sorted(java.util.Comparator.comparing(Strafkatalog.Regel::id)).toList()) {
                        long anzahl = moderation.anzahlRegel(uuid, r.id(), r.fensterMillis());
                        var stufe = r.stufen().get(r.stufenNummer(anzahl) - 1);
                        zeilen.add(new Protokoll.GuiZeile("REGEL", r.grund() + " · Stufe " + r.stufenNummer(anzahl),
                                "Vorschlag: " + stufe.anzeige() + "\nBisher: " + anzahl
                                        + "\nZählt " + r.fensterMillis() / 86_400_000L + " Tage.\nAusführung erst nach Bestätigung.",
                                VelocitySender.hatRecht(absender.get(), stufe.recht())
                                        ? "punish-katalog " + name + " " + r.id() + " --global" : "", name));
                    }
                }
            }
            case Protokoll.GUI_PRUEFUNG -> {
                kopf = "Chatfilter-Prüfung";
                for (var p : moderation.pruefungen(uuid)) {
                    String inhalt = config instanceof VelocityKonfiguration velocity && velocity.chatfilterKlartextUbertragen()
                            && !p.text().isBlank() ? p.text() : "Hash: " + p.hash();
                    zeilen.add(new Protokoll.GuiZeile("PRUEFUNG", "Treffer #" + p.id() + " · " + p.status(),
                            p.quelle() + " · Score " + p.score() + (p.beobachtung() ? " · Beobachtung" : "")
                                    + "\n" + inhalt, "chatfilter-pruefung info " + p.id(), name));
                }
            }
            default -> throw new IllegalArgumentException("Unbekannte Moderationsansicht.");
        }
        return paginieren(anfrage, zeilen, kopf);
    }

    private static String formatZeitpunkt(long zeitstempel) {
        try {
            return ZeitFormat.formatZeitpunkt(zeitstempel);
        } catch (Exception e) {
            return String.valueOf(zeitstempel);
        }
    }

    private static String formatAblauf(Long ablaufAm) {
        if (ablaufAm == null) {
            return "Permanent";
        }
        try {
            return ZeitFormat.formatZeitpunkt(ablaufAm);
        } catch (Exception e) {
            return String.valueOf(ablaufAm);
        }
    }
}

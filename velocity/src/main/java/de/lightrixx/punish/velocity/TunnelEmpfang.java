package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.model.CachedPlayer;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.velocity.StrafListener.TunnelRateBegrenzer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/** Gemeinsame Prüfung und Verarbeitung für Direkttunnel und Plugin-Nachrichten. */
final class TunnelEmpfang {

    private static final Logger LOG = LoggerFactory.getLogger(TunnelEmpfang.class);

    private final ProxyServer proxy;
    private final Logger logger;
    private final PlayerCache playerCache;
    private final AuftragsPlaner planer;
    private final BrueckenKanal kanal;
    private final GuiBrueckenDienst guiDienst;
    private volatile PlatzhalterDienst platzhalterDienst;
    private volatile ChatfilterStaffelService chatfilterStaffel;
    private volatile ModellVerteilung modellVerteilung;
    private volatile TextVerteilung textVerteilung;
    private volatile UpdateVerteilung updateVerteilung;
    private final ConcurrentHashMap<String, TunnelRateBegrenzer> befehlTempo =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TunnelRateBegrenzer> metaTempo =
            new ConcurrentHashMap<>();

    TunnelEmpfang(ProxyServer proxy, Logger logger, PlayerCache playerCache,
                  AuftragsPlaner planer, BrueckenKanal kanal, GuiBrueckenDienst guiDienst) {
        this.proxy = proxy;
        this.logger = logger;
        this.playerCache = playerCache;
        this.planer = planer;
        this.kanal = kanal;
        this.guiDienst = guiDienst;
    }

    void setPlatzhalterDienst(PlatzhalterDienst platzhalterDienst) {
        this.platzhalterDienst = platzhalterDienst;
    }

    void setChatfilterStaffel(ChatfilterStaffelService chatfilterStaffel) {
        this.chatfilterStaffel = chatfilterStaffel;
    }

    void setModellVerteilung(ModellVerteilung modellVerteilung) {
        this.modellVerteilung = modellVerteilung;
    }

    void setTextVerteilung(TextVerteilung textVerteilung) {
        this.textVerteilung = textVerteilung;
    }

    void setUpdateVerteilung(UpdateVerteilung updateVerteilung) {
        this.updateVerteilung = updateVerteilung;
    }

    void verarbeite(RegisteredServer server, byte[] innen) {
        Object bindung = kanal.transportSitzung(server);
        byte[] daten = kanal.eingehendPruefen(server, innen);
        if (daten == null || daten.length == 0) {
            return;
        }
        daten = kanal.sequenzPruefen(server, daten);
        if (daten == null || daten.length == 0) {
            return;
        }
        Protokoll.Paket paket;
        try {
            paket = Protokoll.paket(daten);
        } catch (IOException | RuntimeException e) {
            logger.debug("Ungültiges Bridge-Paket verworfen.", e);
            return;
        }
        try {
            switch (paket.typ()) {
                case Protokoll.HELLO -> {
                    Protokoll.Hello hello = Protokoll.leseHello(paket.nutzdaten());
                    if (kanal.transportSitzung(server) != bindung) break;
                    kanal.beantworteHello(server, hello.serverName(), hello.protokollVersion(),
                            hello.pluginVersion(), hello.variante(), hello.sessionId(), hello.vollSyncAngefordert());
                }
                case Protokoll.BEFEHL_AUSFUEHREN -> {
                    if (!befehlTempoErlaubt(serverNameFuer(server))) {
                        break;
                    }
                    Protokoll.BefehlsAuftrag auftrag = Protokoll.leseBefehl(paket.nutzdaten());
                    kanal.fuehreAus(auftrag.alsUuid(), auftrag.zeile(), server);
                }
                case Protokoll.GUI_ANFRAGE -> guiAnfrage(server, bindung, paket);
                case Protokoll.PLATZHALTER_ANFRAGE -> platzhalterAnfrage(server, paket);
                case Protokoll.CHATFILTER_TREFFER -> chatfilterTreffer(server, paket);
                case Protokoll.MODELL_STAND -> modellStand(server, paket);
                case Protokoll.MODELL_QUITTUNG -> modellQuittung(server, paket);
                case Protokoll.TEXT_STAND -> textStand(server, paket);
                case Protokoll.TEXT_QUITTUNG -> textQuittung(server, paket);
                case Protokoll.UPDATE_STAND -> updateStand(server, bindung, paket);
                case Protokoll.UPDATE_QUITTUNG -> updateQuittung(server, bindung, paket);
                default -> logger.debug("Unbekannter Bridge-Typ {} ignoriert.", paket.typ());
            }
        } catch (IOException | RuntimeException e) {
            logger.debug("Bridge-Anfrage vom Typ {} fehlgeschlagen.", paket.typ(), e);
        }
    }

    private void guiAnfrage(RegisteredServer server, Object bindung, Protokoll.Paket paket) throws IOException {
        if (guiDienst == null) {
            logger.debug("GUI-Anfrage ohne Dienst verworfen.");
            return;
        }
        Protokoll.GuiAnfrage anfrage = Protokoll.leseGuiAnfrage(paket.nutzdaten());
        var spieler = proxy.getPlayer(anfrage.absenderUuid()).orElse(null);
        var verbindung = spieler == null ? null : spieler.getCurrentServer().orElse(null);
        BooleanSupplier gebunden = () -> bindung != null && verbindung != null
                && kanal.transportSitzung(server) == bindung
                && proxy.getPlayer(anfrage.absenderUuid()).orElse(null) == spieler
                && spieler.getCurrentServer().orElse(null) == verbindung
                && trefferGebunden(proxy, server, anfrage.absenderUuid())
                && darfGuiSehen(anfrage.absenderUuid(), anfrage.typ(), anfrage.ziel());
        if (!gebunden.getAsBoolean()) {
            logger.warn("GUI-Anfrage abgewiesen (Recht oder Bridge-Bindung fehlt, Typ={}).",
                    anfrage.typ());
            try {
                kanal.sendeAnInSitzung(server, bindung, Protokoll.guiAntwort(
                        new Protokoll.GuiAntwort(anfrage.requestId(), false,
                                "Keine Berechtigung.", 1, 1, 0, List.of())));
            } catch (IOException | RuntimeException e) {
                logger.debug("GUI-Ablehnung konnte nicht gesendet werden.", e);
            }
            return;
        }
        try {
            planer.aufgabeAsync(() -> {
                Protokoll.GuiAntwort antwort;
                try {
                    if (!gebunden.getAsBoolean()) { return; }
                    antwort = guiDienst.beantworte(anfrage, gebunden, bindung);
                } catch (RuntimeException e) {
                    logger.debug("GUI-Anfrage fehlgeschlagen.", e);
                    antwort = new Protokoll.GuiAntwort(anfrage.requestId(), false,
                            "Fehler auf dem Proxy.", 1, 1, 0, List.of());
                }
                try {
                    if (gebunden.getAsBoolean()) {
                        kanal.sendeAnInSitzung(server, bindung, Protokoll.guiAntwort(antwort));
                    }
                } catch (IOException | RuntimeException e) {
                    logger.debug("GUI-Antwort konnte nicht gesendet werden.", e);
                }
            });
        } catch (RuntimeException e) {
            logger.debug("GUI-Anfrage konnte nicht geplant werden.", e);
        }
    }

    private void platzhalterAnfrage(RegisteredServer server, Protokoll.Paket paket) throws IOException {
        PlatzhalterDienst dienst = platzhalterDienst;
        if (dienst == null) {
            logger.debug("Platzhalter-Anfrage ohne Dienst verworfen.");
            return;
        }
        Protokoll.PlatzhalterAnfrage anfrage =
                Protokoll.lesePlatzhalterAnfrage(paket.nutzdaten());
        if (!trefferGebunden(proxy, server, anfrage.absenderUuid())
                || !darfPlatzhalterSehen(anfrage.absenderUuid(), anfrage.ziel())) {
            logger.warn("Platzhalter-Anfrage abgewiesen (Recht oder Bridge-Bindung fehlt).");
            try {
                kanal.sendePlatzhalterAntwort(server, Protokoll.platzhalterAntwort(
                        Protokoll.PlatzhalterAntwort.fehler(anfrage.requestId())));
            } catch (IOException | RuntimeException e) {
                logger.debug("Platzhalter-Ablehnung konnte nicht gesendet werden.", e);
            }
            return;
        }
        try {
            planer.aufgabeAsync(() -> {
                Protokoll.PlatzhalterAntwort antwort;
                try {
                    antwort = dienst.beantworte(anfrage);
                } catch (RuntimeException e) {
                    logger.debug("Platzhalter-Anfrage fehlgeschlagen.", e);
                    antwort = Protokoll.PlatzhalterAntwort.fehler(anfrage.requestId());
                }
                try {
                    kanal.sendePlatzhalterAntwort(server, Protokoll.platzhalterAntwort(antwort));
                } catch (IOException | RuntimeException e) {
                    logger.debug("Platzhalter-Antwort konnte nicht gesendet werden.", e);
                }
            });
        } catch (RuntimeException e) {
            logger.debug("Platzhalter-Anfrage konnte nicht geplant werden.", e);
        }
    }

    private void chatfilterTreffer(RegisteredServer server, Protokoll.Paket paket) throws IOException {
        ChatfilterStaffelService staffel = chatfilterStaffel;
        if (staffel == null) {
            logger.debug("Chatfilter-Treffer ohne Dienst verworfen.");
            return;
        }
        Protokoll.ChatfilterTreffer treffer =
                Protokoll.leseChatfilterTreffer(paket.nutzdaten());
        if (!trefferGebunden(proxy, server, treffer.uuid())) {
            logger.debug("Chatfilter-Treffer verworfen (Ziel nicht auf meldendem Server).");
            return;
        }
        plane("Chatfilter-Meldung", () -> staffel.melde(treffer.uuid(), treffer.name(), treffer));
    }

    private void modellStand(RegisteredServer server, Protokoll.Paket paket) throws IOException {
        if (!metaTempoErlaubt(serverNameFuer(server), paket.typ())) {
            return;
        }
        ModellVerteilung verteilung = modellVerteilung;
        if (verteilung == null) {
            logger.debug("Modell-Stand ohne Dienst verworfen.");
            return;
        }
        Protokoll.ModellStand stand =
                Protokoll.leseModellStand(paket.nutzdaten());
        plane("Modell-Stand", () -> verteilung.standEmpfangen(server, stand.modellHash(), stand.vocabHash()));
    }

    private void modellQuittung(RegisteredServer server, Protokoll.Paket paket) throws IOException {
        ModellVerteilung verteilung = modellVerteilung;
        if (verteilung == null) {
            logger.debug("Modell-Quittung ohne Dienst verworfen.");
            return;
        }
        Protokoll.ModellQuittung quittung =
                Protokoll.leseModellQuittung(paket.nutzdaten());
        verteilung.quittungEmpfangen(server, quittung);
    }

    private void textStand(RegisteredServer server, Protokoll.Paket paket) throws IOException {
        if (!metaTempoErlaubt(serverNameFuer(server), paket.typ())) {
            return;
        }
        TextVerteilung verteilung = textVerteilung;
        if (verteilung == null) {
            logger.debug("Text-Stand ohne Dienst verworfen.");
            return;
        }
        Protokoll.TextStand stand =
                Protokoll.leseTextStand(paket.nutzdaten());
        plane("Text-Stand", () -> verteilung.standEmpfangen(server, stand.paketHash()));
    }

    private void textQuittung(RegisteredServer server, Protokoll.Paket paket) throws IOException {
        TextVerteilung verteilung = textVerteilung;
        if (verteilung == null) {
            logger.debug("Text-Quittung ohne Dienst verworfen.");
            return;
        }
        Protokoll.TextQuittung quittung =
                Protokoll.leseTextQuittung(paket.nutzdaten());
        verteilung.quittungEmpfangen(server, quittung);
    }

    private void updateStand(RegisteredServer server, Object bindung, Protokoll.Paket paket) throws IOException {
        if (!metaTempoErlaubt(serverNameFuer(server), paket.typ())) {
            return;
        }
        Protokoll.UpdateStand stand = Protokoll.leseUpdateStand(paket.nutzdaten());
        String kanonisch = server.getServerInfo().getName();
        if (bindung == null || kanal.transportSitzung(server) != bindung) { return; }
        kanal.merkeStand(server, bindung, stand);
        UpdateVerteilung verteilung = updateVerteilung;
        if (verteilung != null) {
            verteilung.standEmpfangen(server, kanonisch, stand.variante(), stand.version(),
                    bindung, stand.vorgemerkt());
        }
    }

    private void updateQuittung(RegisteredServer server, Object bindung, Protokoll.Paket paket) throws IOException {
        UpdateVerteilung verteilung = updateVerteilung;
        if (verteilung == null) {
            logger.debug("Update-Quittung ohne Dienst verworfen.");
            return;
        }
        verteilung.empfangeQuittung(server, bindung, paket.nutzdaten());
    }

    private void plane(String typ, Runnable auftrag) {
        planer.aufgabeAsync(() -> {
            try {
                auftrag.run();
            } catch (RuntimeException e) {
                logger.debug("{} konnte nicht verarbeitet werden.", typ, e);
            }
        });
    }

    private boolean befehlTempoErlaubt(String serverName) {
        var begrenzer = befehlTempo.computeIfAbsent(serverName,
                k -> new TunnelRateBegrenzer(20.0d, 20.0d, System::currentTimeMillis));
        if (begrenzer.versuche()) {
            return true;
        }
        logger.debug("BEFEHL_AUSFUEHREN von '{}' verworfen (Rate-Limit 20/s).", serverName);
        return false;
    }

    private boolean metaTempoErlaubt(String serverName, int typ) {
        String schluessel = serverName + "|" + typ;
        var begrenzer = metaTempo.computeIfAbsent(schluessel,
                k -> new TunnelRateBegrenzer(1.0d, 1.0d, System::currentTimeMillis));
        if (begrenzer.versuche()) {
            return true;
        }
        logger.debug("Transfer-Stand von '{}' (Typ {}) verworfen (Rate-Limit 1/s).", serverName, typ);
        return false;
    }

    private static String serverNameFuer(RegisteredServer server) {
        try {
            String name = server == null ? null : server.getServerInfo().getName();
            return name == null || name.isBlank() ? "?" : name;
        } catch (RuntimeException e) {
            LOG.debug("Servername einer Bridge konnte nicht ermittelt werden.", e);
            return "?";
        }
    }

    static boolean trefferGebunden(ProxyServer proxy, RegisteredServer melder, UUID ziel) {
        if (proxy == null || melder == null || ziel == null) {
            return false;
        }
        try {
            var spieler = proxy.getPlayer(ziel).orElse(null);
            if (spieler == null) {
                return false;
            }
            var verbindung = spieler.getCurrentServer().orElse(null);
            if (verbindung == null || verbindung.getServer() == null) {
                return false;
            }
            String erwartet;
            String ist;
            try {
                erwartet = melder.getServerInfo().getName();
                ist = verbindung.getServer().getServerInfo().getName();
            } catch (RuntimeException e) {
                LOG.debug("Serverbindung eines Chatfilter-Treffers für {} konnte nicht geprüft werden.", ziel, e);
                return false;
            }
            return erwartet != null && erwartet.equalsIgnoreCase(ist);
        } catch (RuntimeException e) {
            LOG.debug("Spielerverbindung eines Chatfilter-Treffers für {} konnte nicht ermittelt werden.", ziel, e);
            return false;
        }
    }

    private boolean hatRecht(UUID uuid, String knoten) {
        if (uuid == null || knoten == null || knoten.isBlank()) {
            return false;
        }
        try {
            return proxy.getPlayer(uuid).map(spieler -> {
                try {
                    return VelocitySender.hatRecht(spieler, knoten);
                } catch (RuntimeException e) {
                    logger.debug("Recht {} für {} konnte nicht geprüft werden.", knoten, uuid, e);
                    return false;
                }
            }).orElse(false);
        } catch (RuntimeException e) {
            logger.debug("Spieler für Rechteprüfung {} für {} konnte nicht ermittelt werden.", knoten, uuid, e);
            return false;
        }
    }

    private boolean istSelbst(UUID absender, String ziel) {
        if (absender == null || ziel == null || ziel.isBlank()) {
            return false;
        }
        try {
            Optional<Player> spieler = proxy.getPlayer(absender);
            if (spieler.isPresent()) {
                if (absender.equals(spieler.get().getUniqueId())) {
                    String name = spieler.get().getUsername();
                    if (name != null && name.equalsIgnoreCase(ziel.trim())) {
                        return true;
                    }
                }
            }
            Optional<CachedPlayer> cached = playerCache.findenNachName(ziel.trim());
            return cached.isPresent() && absender.equals(cached.get().uuid());
        } catch (RuntimeException e) {
            logger.debug("Selbstprüfung für {} und Ziel '{}' fehlgeschlagen.", absender, ziel, e);
            return false;
        }
    }

    boolean darfGuiSehen(UUID absender, String typ, String ziel) {
        if (typ == null) {
            return false;
        }
        String norm = typ.trim().toUpperCase(Locale.ROOT);
        if (Protokoll.GUI_KATALOG.equals(norm) || Protokoll.GUI_RECHTE.equals(norm)
                || Protokoll.GUI_AKTION.equals(norm)) {
            return absender != null && hatRecht(absender, "punish.gui");
        }
        if (absender == null) {
            return false;
        }
        boolean selbst = istSelbst(absender, ziel);
        return switch (norm) {
            case Protokoll.GUI_STATUS -> selbst
                    ? (hatRecht(absender, "punish.own") || hatRecht(absender, "punish.status"))
                    : hatRecht(absender, "punish.status");
            case Protokoll.GUI_HISTORY -> selbst
                    ? (hatRecht(absender, "punish.own") || hatRecht(absender, "punish.history"))
                    : hatRecht(absender, "punish.history");
            case Protokoll.GUI_REPORTS, Protokoll.GUI_REPORT_INFO -> hatRecht(absender, "punish.reports");
            case Protokoll.GUI_FAELLE, Protokoll.GUI_FALL -> hatRecht(absender, "punish.gui")
                    && hatRecht(absender, "punish.fall");
            case Protokoll.GUI_STRAFKATALOG -> hatRecht(absender, "punish.gui")
                    && hatRecht(absender, "punish.katalog");
            case Protokoll.GUI_PRUEFUNG -> hatRecht(absender, "punish.gui")
                    && hatRecht(absender, "punish.chatfilter.pruefung");
            case Protokoll.GUI_DOSSIER -> hatRecht(absender, "punish.gui")
                    && hatRecht(absender, "punish.status")
                    && hatRecht(absender, "punish.history")
                    && hatRecht(absender, "punish.reports");
            default -> false;
        };
    }

    private boolean darfPlatzhalterSehen(UUID absender, String ziel) {
        if (absender == null) {
            return false;
        }
        if (ziel == null || ziel.isBlank()) {
            return true;
        }
        if (istSelbst(absender, ziel)) {
            return true;
        }
        return hatRecht(absender, "punish.status");
    }
}

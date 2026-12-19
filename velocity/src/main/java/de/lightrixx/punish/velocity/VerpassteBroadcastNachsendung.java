package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.model.VerpassteNachricht;
import de.lightrixx.punish.service.BroadcastService;
import de.lightrixx.punish.storage.VerpassteBroadcastsRepository;
import org.slf4j.Logger;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class VerpassteBroadcastNachsendung {

    private record LoginFenster(Player spieler, long seit, long bis) {
    }

    private final ProxyServer proxy;
    private final Logger logger;
    private final VelocityKonfiguration config;
    private final AuftragsPlaner planer;
    private final ConcurrentHashMap<UUID, LoginFenster> loginBasis = new ConcurrentHashMap<>();
    private volatile VerpassteBroadcastsRepository verpasstAblage;
    private volatile SpielerVerzeichnis verpasstVerzeichnis;
    private volatile BroadcastService verpasstBroadcast;

    VerpassteBroadcastNachsendung(ProxyServer proxy, Logger logger, VelocityKonfiguration config, AuftragsPlaner planer) {
        this.proxy = proxy;
        this.logger = logger;
        this.config = config;
        this.planer = planer;
    }

    void setDienste(VerpassteBroadcastsRepository ablage, SpielerVerzeichnis verzeichnis, BroadcastService broadcast) {
        this.verpasstAblage = ablage;
        this.verpasstVerzeichnis = verzeichnis;
        this.verpasstBroadcast = broadcast;
    }

    void merkeLogin(UUID uuid, Player spieler, long seit, long bis) {
        loginBasis.put(uuid, new LoginFenster(spieler, seit, bis));
    }

    void entferneLogin(UUID uuid, Player spieler) {
        var fenster = loginBasis.get(uuid);
        if (fenster != null && fenster.spieler() == spieler) {
            loginBasis.remove(uuid, fenster);
        }
    }

    void beiServerbeitritt(UUID uuid, Player spieler) {
        var fenster = loginBasis.get(uuid);
        if (fenster != null && fenster.spieler() == spieler && loginBasis.remove(uuid, fenster)) {
            sendeVerpassteNach(uuid, fenster);
        }
    }

    private void sendeVerpassteNach(UUID uuid, LoginFenster fenster) {
        VerpassteBroadcastsRepository ablage = verpasstAblage;
        SpielerVerzeichnis verzeichnis = verpasstVerzeichnis;
        BroadcastService broadcast = verpasstBroadcast;
        if (ablage == null || verzeichnis == null || broadcast == null) {
            return;
        }
        try {
            if (!config.verpassteBroadcastsAktiv()) {
                return;
            }
        } catch (Exception e) {
            logger.debug("Verpasst-Aktiv-Lookup fehlgeschlagen, keine Nachsendung.", e);
            return;
        }
        try {
            planer.spaeter(() -> liefereVerpasst(uuid, fenster, ablage, verzeichnis, broadcast), 20L);
        } catch (IllegalStateException e) {
            logger.debug("Verpasst-Nachsendung konnte nicht eingeplant werden.");
        }
    }

    private void liefereVerpasst(UUID uuid, LoginFenster fenster, VerpassteBroadcastsRepository ablage,
                                 SpielerVerzeichnis verzeichnis, BroadcastService broadcast) {
        try {
            if (proxy.getPlayer(uuid).orElse(null) != fenster.spieler()) {
                return;
            }
            if (!verzeichnis.hatRecht(uuid, Permissions.BROADCAST_RECEIVE_ALL.node())) {
                try {
                    ablage.cursorSetzen(uuid, fenster.bis());
                } catch (Exception e) {
                    logger.debug("Missed-Cursor-Update (ohne Recht) fehlgeschlagen.", e);
                }
                return;
            }
            long cursor = 0L;
            try {
                cursor = ablage.cursorFuer(uuid).orElse(0L);
            } catch (Exception e) {
                logger.debug("Missed-Cursor-Lookup fehlgeschlagen.", e);
            }
            List<VerpassteNachricht> offen;
            long stand = fenster.bis() - 1L;
            long ab = Math.max(fenster.seit(), cursor);
            try {
                offen = ablage.momentaufnahme().stream()
                        .filter(e -> e.zeitstempel() > ab && e.zeitstempel() <= stand).toList();
            } catch (Exception e) {
                logger.debug("Missed-Abruf fehlgeschlagen.", e);
                return;
            }
            if (!offen.isEmpty()) {
                try {
                    for (int von = 0; von < offen.size(); von += VerpassteBroadcastsRepository.MAX_ABRUF) {
                        broadcast.liefereVerpassteNach(uuid, offen.subList(von,
                                Math.min(offen.size(), von + VerpassteBroadcastsRepository.MAX_ABRUF)));
                    }
                } catch (Exception e) {
                    logger.debug("Verpasst-Nachsendung fehlgeschlagen.", e);
                    return;
                }
            }
            if (proxy.getPlayer(uuid).orElse(null) != fenster.spieler() || verzeichnis.onlineSpieler(uuid).isEmpty()
                    || !verzeichnis.hatRecht(uuid, Permissions.BROADCAST_RECEIVE_ALL.node())
                    || !config.verpassteBroadcastsAktiv()) {
                return;
            }
            try {
                ablage.cursorSetzen(uuid, stand);
            } catch (Exception e) {
                logger.debug("Missed-Cursor-Update fehlgeschlagen.", e);
            }
        } catch (Exception e) {
            logger.debug("Verpasst-Nachsendung fehlgeschlagen.", e);
        }
    }
}

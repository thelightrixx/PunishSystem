package de.lightrixx.punish.velocity;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.RangBuendel;
import net.kyori.adventure.text.Component;

import java.util.Objects;
import java.util.UUID;

public final class VelocitySender implements BefehlsSender {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(VelocitySender.class);
    private final CommandSource quelle;

    public VelocitySender(CommandSource quelle) {
        this.quelle = Objects.requireNonNull(quelle, "Die Quelle darf nicht null sein.");
    }

    public CommandSource quelle() {
        return quelle;
    }

    @Override
    public void nachricht(Component nachricht) {
        Objects.requireNonNull(nachricht, "Die Nachricht darf nicht null sein.");
        try {
            quelle.sendMessage(nachricht);
        } catch (Exception e) {
            LOG.debug("Nachricht senden fehlgeschlagen.", e);
        }
    }

    @Override
    public boolean hatRecht(String knoten) {
        return hatRecht(quelle, knoten);
    }

    static boolean hatRecht(com.velocitypowered.api.permission.PermissionSubject quelle, String knoten) {
        if (quelle == null || knoten == null || knoten.isBlank()) {
            return false;
        }
        try {
            if (quelle.getPermissionValue(knoten) == com.velocitypowered.api.permission.Tristate.FALSE) {
                return false;
            }
            return RangBuendel.gewaehrt(quelle::hasPermission, knoten);
        } catch (Exception e) {
            LOG.debug("Rechteprüfung für {} fehlgeschlagen.", knoten, e);
            return false;
        }
    }

    @Override
    public boolean istSpieler() {
        return quelle instanceof Player;
    }

    @Override
    public UUID spielerUuid() {
        if (quelle instanceof Player spieler) {
            try {
                return spieler.getUniqueId();
            } catch (Exception e) {
                LOG.debug("Spieler-UUID konnte nicht ermittelt werden.", e);
                return null;
            }
        }
        return null;
    }

    @Override
    public String name() {
        if (quelle instanceof Player spieler) {
            try {
                String name = spieler.getUsername();
                if (name != null && !name.isBlank()) {
                    return name;
                }
            } catch (Exception e) {
                LOG.debug("Spielername-Lookup fehlgeschlagen.", e);
            }
            return "Unbekannt (" + spielerUuid() + ")";
        }
        return "Konsole";
    }

    @Override
    public String herkunft() {

        if (quelle instanceof Player spieler) {
            try {
                return spieler.getCurrentServer()
                        .map(v -> v.getServerInfo().getName())
                        .filter(n -> !n.isBlank())
                        .map(String::trim)
                        .map(s -> s.toLowerCase(java.util.Locale.ROOT))
                        .orElse(null);
            } catch (Exception e) {
                LOG.debug("Herkunftsserver konnte nicht ermittelt werden.", e);
                return null;
            }
        }
        return "konsole";
    }
}

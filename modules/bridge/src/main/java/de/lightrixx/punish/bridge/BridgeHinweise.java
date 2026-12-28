package de.lightrixx.punish.bridge;

import de.lightrixx.punish.chatfilter.FilterTreffer;
import de.lightrixx.punish.chatfilter.TrefferQuelle;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.util.MiniMessageUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

record BridgeHinweise(BridgeKonfiguration config, MiniMessage miniMessage) {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeHinweise.class);

    void sendeSyncLaeuft(Player spieler) {
        String vorlage;
        try {
            vorlage = config.nachricht(MessageKeys.MUTE_SYNC_LAEUFT);
        } catch (RuntimeException e) {
            LOG.debug("Sync-Hinweis konnte nicht aus der Konfiguration gelesen werden.", e);
            vorlage = "<yellow>Strafen werden geladen, bitte kurz warten.";
        }
        if (vorlage == null || vorlage.isBlank()) {
            vorlage = "<yellow>Strafen werden geladen, bitte kurz warten.";
        }
        try {
            spieler.sendMessage(mitPraefix(vorlage));
        } catch (RuntimeException e) {
            LOG.debug("Formatierter Sync-Hinweis konnte nicht gesendet werden.", e);
            try {
                spieler.sendMessage(Component.text("Strafen werden geladen, bitte kurz warten."));
            } catch (RuntimeException fallbackFehler) {
                LOG.debug("Sync-Hinweis konnte nicht gesendet werden.", fallbackFehler);
            }
        }
    }

    Component fallbackKick() {
        try {
            return miniMessage.deserialize("<red>Login derzeit nicht möglich. Bitte erneut versuchen.");
        } catch (RuntimeException e) {
            LOG.debug("Fallback-Sperrtext konnte nicht formatiert werden.", e);
            return Component.text("Login derzeit nicht möglich. Bitte erneut versuchen.");
        }
    }

    Component syncKick() {
        try {
            return miniMessage.deserialize(
                    "<yellow>Server startet noch (Sync läuft).<newline><gray>Bitte in wenigen Sekunden erneut joinen.");
        } catch (RuntimeException e) {
            LOG.debug("Sync-Sperrtext konnte nicht formatiert werden.", e);
            return Component.text("Server startet noch (Sync läuft). Bitte in wenigen Sekunden erneut joinen.");
        }
    }

    void sendeChatfilterBlockiert(Player spieler, FilterTreffer treffer) {
        String quelle = treffer.quelle() == TrefferQuelle.KI ? "KI" : "Wortliste";
        String kanal = treffer.kanal() == null ? "Chat" : treffer.kanal().anzeige();
        Map<String, String> platzhalter = Map.of("quelle", quelle, "kanal", kanal);
        String vorlage = config.nachricht(MessageKeys.CHATFILTER_BLOCKIERT);
        String ersetzt = MiniMessageUtil.ersetzen(vorlage, platzhalter);
        try {
            spieler.sendMessage(mitPraefix(ersetzt));
        } catch (RuntimeException e) {
            LOG.debug("Formatierter Chatfilter-Hinweis konnte nicht gesendet werden.", e);
            try {
                spieler.sendMessage(Component.text(ersetzt));
            } catch (RuntimeException fallbackFehler) {
                LOG.debug("Fallback-Nachricht konnte nicht gesendet werden.", fallbackFehler);
            }
        }
    }

    private Component mitPraefix(String ersetzt) {
        Component praefix;
        try {
            praefix = miniMessage.deserialize(config.praefix());
        } catch (RuntimeException e) {
            LOG.debug("Nachrichtenpräfix konnte nicht formatiert werden.", e);
            praefix = Component.text("[PunishSystem]");
        }
        Component inhalt;
        try {
            inhalt = miniMessage.deserialize(ersetzt);
        } catch (RuntimeException e) {
            LOG.debug("Nachricht konnte nicht formatiert werden.", e);
            inhalt = Component.text(ersetzt);
        }
        return praefix.append(Component.space()).append(inhalt);
    }

    void sperre(Player spieler, String schluessel, String grund, String verbleibend) {
        String ersetzt = MiniMessageUtil.ersetzen(config.nachricht(schluessel),
                Map.of("verbleibend", verbleibend, "grund", grund));
        try {
            sendeMitLeerzeilen(spieler, mitPraefix(ersetzt));
        } catch (RuntimeException e) {
            LOG.debug("Formatierte Sperrmeldung konnte nicht gesendet werden.", e);
            try {
                sendeMitLeerzeilen(spieler, Component.text(ersetzt));
            } catch (RuntimeException fallbackFehler) {
                LOG.debug("Fallback-Nachricht konnte nicht gesendet werden.", fallbackFehler);
            }
        }
    }

    private void sendeMitLeerzeilen(Player spieler, Component nachricht) {
        spieler.sendMessage(Component.empty());
        spieler.sendMessage(nachricht);
        spieler.sendMessage(Component.empty());
    }
}

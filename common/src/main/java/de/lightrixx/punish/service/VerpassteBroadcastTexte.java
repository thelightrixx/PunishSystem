package de.lightrixx.punish.service;

import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.OnlineSpieler;
import de.lightrixx.punish.model.VerpassteNachricht;
import de.lightrixx.punish.util.MiniMessageUtil;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.function.Consumer;

public final class VerpassteBroadcastTexte {
    private static final Logger LOG = LoggerFactory.getLogger(VerpassteBroadcastTexte.class);
    private final Konfiguration config;
    private final OnlineSpieler ziel;
    private final Consumer<Component> sende;
    private final Component praefix;
    private final Component marker;

    public VerpassteBroadcastTexte(Konfiguration config, OnlineSpieler ziel, Consumer<Component> sende) {
        this.config = config;
        this.ziel = ziel;
        this.sende = sende;
        this.praefix = formatiere(config.praefix(), "[PunishSystem]").append(Component.space());
        this.marker = formatiere(config.verpasstePrefix(), "[Verpasst] ");
    }

    public void beginne(int anzahl) {
        if (ChatAbstand.brauchtFuehrendeLeerzeile(ziel)) {
            sende.accept(Component.empty());
        }
        String text = MiniMessageUtil.ersetzen(config.verpassteKopf(), Map.of("anzahl", Integer.toString(anzahl)));
        sende.accept(praefix.append(formatiere(text, text)));
    }

    public void nachricht(VerpassteNachricht eintrag) {
        sende.accept(praefix.append(marker).append(formatiere(eintrag.text(), eintrag.text())));
    }

    public void ende() {
        ChatAbstand.markiere(ziel);
        sende.accept(Component.empty());
    }

    private static Component formatiere(String vorlage, String fallback) {
        try {
            return MiniMessageUtil.miniMessage().deserialize(vorlage);
        } catch (RuntimeException e) {
            LOG.debug("Vorlage für verpasste Broadcasts konnte nicht formatiert werden.", e);
            return Component.text(fallback);
        }
    }
}

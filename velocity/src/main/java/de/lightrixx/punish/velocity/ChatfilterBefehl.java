package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.chatfilter.WortlistenFilter;
import de.lightrixx.punish.command.PunishCommand;
import de.lightrixx.punish.core.AuftragsPlaner;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.core.Permissions;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.service.MessageService;
import de.lightrixx.punish.service.ProtectionService;
import de.lightrixx.punish.storage.PlayerCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ChatfilterBefehl extends PunishCommand {

    private static final Logger LOG = LoggerFactory.getLogger(ChatfilterBefehl.class);

    private static final List<String> UNTERBEFEHLE =
            List.of("on", "off", "ai_on", "ai_off", "add", "remove", "list", "test", "sync");

    private volatile BrueckenKanal brueckenKanal;

    public ChatfilterBefehl(MessageService messageService,
                            VelocityKonfiguration configManager,
                            ProtectionService protectionService,
                            PlayerCache playerCache,
                            AuftragsPlaner taskScheduler,
                            SpielerVerzeichnis verzeichnis,
                            ProxyServer proxy) {
        super(messageService, configManager, protectionService, playerCache, taskScheduler,
                Objects.requireNonNull(verzeichnis, "Das Spielerverzeichnis darf nicht null sein."));
        Objects.requireNonNull(proxy, "Der Proxy darf nicht null sein.");
    }

    public void setBrueckenKanal(BrueckenKanal kanal) {
        this.brueckenKanal = kanal;
    }

    @Override
    protected String recht() {
        return Permissions.PUNISH_CHATFILTER.node();
    }

    @Override
    public boolean hatRecht(BefehlsSender sender, String[] args) {
        if (istSync(args)) {
            return args.length == 1 && sender != null && sender.hatRecht(Permissions.PUNISH_CHATFILTER_SYNC.node());
        }
        return super.hatRecht(sender, args);
    }

    @Override
    public boolean sichtbarFuer(BefehlsSender sender) {
        return super.sichtbarFuer(sender)
                || (sender != null && sender.hatRecht(Permissions.PUNISH_CHATFILTER_SYNC.node()));
    }

    private static boolean istSync(String[] args) {
        return args != null && args.length > 0 && args[0] != null
                && "sync".equalsIgnoreCase(args[0].trim());
    }

    @Override
    public boolean unterstuetztScope() {
        return false;
    }

    @Override
    public void ausfuehren(BefehlsSender sender, String[] args) {
        if (args.length == 0) {
            messageService.senden(sender, MessageKeys.CHATFILTER_SYNTAX);
            return;
        }
        BrueckenKanal kanal = brueckenKanal;
        if (kanal == null) {
            LOG.warn("Chatfilter-Befehl ohne Brückenkanal.");
            messageService.senden(sender, MessageKeys.RELOAD_FEHLER);
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "on" -> {
                kanal.chatfilterSteuerungAnAlle(Boolean.TRUE, null);
                messageService.senden(sender, MessageKeys.CHATFILTER_AN);
            }
            case "off" -> {
                kanal.chatfilterSteuerungAnAlle(Boolean.FALSE, null);
                messageService.senden(sender, MessageKeys.CHATFILTER_AUS);
            }
            case "ai_on" -> {
                kanal.chatfilterSteuerungAnAlle(null, Boolean.TRUE);
                messageService.senden(sender, MessageKeys.CHATFILTER_AI_AN);
            }
            case "ai_off" -> {
                kanal.chatfilterSteuerungAnAlle(null, Boolean.FALSE);
                messageService.senden(sender, MessageKeys.CHATFILTER_AI_AUS);
            }
            case "add" -> bearbeiteWort(sender, kanal, args, true);
            case "remove" -> bearbeiteWort(sender, kanal, args, false);
            case "list" -> verarbeiteListe(sender, kanal);
            case "test" -> verarbeiteTest(sender, kanal, args);
            case "sync" -> {
                if (args.length != 1) {
                    messageService.senden(sender, MessageKeys.CHATFILTER_SYNTAX);
                    return;
                }
                boolean modell = kanal.modellSyncAnAlle();
                boolean texte = kanal.textSyncAnAlle();
                if (modell || texte) {
                    messageService.senden(sender, MessageKeys.CHATFILTER_SYNC_STAND, Map.of(
                            "modell", modell ? "angefordert" : "nicht gestartet",
                            "texte", texte ? "angefordert" : "nicht gestartet"));
                } else {
                    messageService.senden(sender, MessageKeys.CHATFILTER_SYNC_FEHLT);
                }
            }
            default -> messageService.senden(sender, MessageKeys.CHATFILTER_SYNTAX);
        }
    }

    private void bearbeiteWort(BefehlsSender sender, BrueckenKanal kanal, String[] args, boolean hinzufuegen) {
        if (args.length < 2) {
            messageService.senden(sender, MessageKeys.CHATFILTER_SYNTAX);
            return;
        }
        String roh = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)).trim();
        Optional<String> wort = WortlistenFilter.gueltigerEintrag(roh);
        if (wort.isEmpty()) {
            messageService.senden(sender, MessageKeys.CHATFILTER_WORT_UNGUELTIG);
            return;
        }
        TextVerteilung.WortAenderung ergebnis;
        try {
            ergebnis = kanal.textWortBearbeiten(wort.get(), hinzufuegen);
        } catch (RuntimeException e) {
            LOG.warn("Zentrale Wortliste konnte nicht geändert werden.", e);
            messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
            return;
        }
        switch (ergebnis.status()) {
            case GESPEICHERT -> messageService.senden(sender, MessageKeys.CHATFILTER_WORT_GESPEICHERT,
                    Map.of("wort", wort.get(), "anzahl", String.valueOf(ergebnis.anzahl()),
                            "aktion", hinzufuegen ? "hinzugefügt" : "entfernt",
                            "versand", ergebnis.syncAngestossen() ? "angefordert" : "nicht gestartet"));
            case VORHANDEN -> messageService.senden(sender, MessageKeys.CHATFILTER_WORT_VORHANDEN,
                    Map.of("wort", wort.get()));
            case NICHT_GEFUNDEN -> messageService.senden(sender, MessageKeys.CHATFILTER_REMOVE_NICHT_GEFUNDEN,
                    Map.of("wort", wort.get()));
            case UNGUELTIG -> messageService.senden(sender, MessageKeys.CHATFILTER_WORT_UNGUELTIG);
            case ZU_GROSS -> messageService.senden(sender, MessageKeys.CHATFILTER_WORTLISTE_VOLL);
            case DATEIFEHLER -> messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
        }
    }

    private void verarbeiteListe(BefehlsSender sender, BrueckenKanal kanal) {
        List<String> woerter;
        try {
            woerter = kanal.textWoerter();
        } catch (Exception e) {
            LOG.warn("Wortliste konnte nicht gelesen werden.", e);
            messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
            return;
        }
        List<net.kyori.adventure.text.Component> zeilen = new java.util.ArrayList<>();
        zeilen.add(messageService.komponente(MessageKeys.CHATFILTER_LISTE_KOPF,
                Map.of("anzahl", String.valueOf(woerter.size()))));
        if (woerter.isEmpty()) {
            zeilen.add(messageService.komponenteOhnePraefix(MessageKeys.CHATFILTER_LISTE_LEER, Map.of()));
        } else {
            for (String wort : woerter) {
                zeilen.add(messageService.komponenteOhnePraefix(MessageKeys.CHATFILTER_LISTE_EINTRAG,
                        Map.of("wort", wort)));
            }
        }
        messageService.sendeBlock(sender, zeilen);
    }

    private void verarbeiteTest(BefehlsSender sender, BrueckenKanal kanal, String[] args) {
        if (args.length < 2) {
            messageService.senden(sender, MessageKeys.CHATFILTER_SYNTAX);
            return;
        }
        String text = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)).trim();
        List<String> woerter;
        try {
            woerter = kanal.textWoerter();
        } catch (Exception e) {
            LOG.warn("Wortliste für Chatfilter-Test nicht lesbar.", e);
            messageService.senden(sender, MessageKeys.AKTION_FEHLGESCHLAGEN);
            return;
        }
        if (woerter.isEmpty()) {
            messageService.senden(sender, MessageKeys.CHATFILTER_TEST_SAUBER, Map.of("text", text));
            return;
        }
        Optional<String> treffer;
        try {
            treffer = new WortlistenFilter(woerter).ersterTreffer(text);
        } catch (Exception e) {
            LOG.warn("Chatfilter-Test konnte nicht ausgeführt werden.", e);
            messageService.senden(sender, MessageKeys.RELOAD_FEHLER);
            return;
        }
        if (treffer.isPresent()) {
            messageService.senden(sender, MessageKeys.CHATFILTER_TEST_TREFFER, Map.of(
                    "wort", treffer.get(),
                    "text", text));
        } else {
            messageService.senden(sender, MessageKeys.CHATFILTER_TEST_SAUBER, Map.of("text", text));
        }
    }

    @Override
    public String tooltipFuer(String vorschlag, String[] args) {
        return "Unterbefehl";
    }

    @Override
    public List<String> vervollstaendigen(BefehlsSender sender, String[] args) {
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0];
            return filtere(UNTERBEFEHLE.stream()
                    .filter(name -> hatRecht(sender, new String[]{name})).toList(), prefix);
        }
        if (args.length == 2 && args[0] != null
                && "remove".equalsIgnoreCase(args[0].trim()) && brueckenKanal != null && hatRecht(sender, args)) {
            try {
                return filtere(brueckenKanal.textWoerter(), args[1] == null ? "" : args[1]);
            } catch (Exception e) {
                LOG.debug("Wort-Vorschläge konnten nicht geladen werden.", e);
            }
        }
        return List.of();
    }
}

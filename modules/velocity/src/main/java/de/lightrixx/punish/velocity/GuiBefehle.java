package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import de.lightrixx.punish.command.PunishCommand;
import de.lightrixx.punish.core.BefehlsSender;
import de.lightrixx.punish.core.MessageKeys;
import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.net.Protokoll;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.SpeicherTransaktion;
import de.lightrixx.punish.util.TimeParser;
import net.kyori.adventure.text.Component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Nur registrierte Pluginbefehle. Der Rückgabewert von Brigadier sagt nichts über die Speicherung aus. */
public final class GuiBefehle {
    private static final Set<String> ERFOLG = Set.of(MessageKeys.STRAFE_BESTAETIGT, MessageKeys.KICK_ERFOLGREICH,
            MessageKeys.NOTE_ADD_ERFOLG, MessageKeys.WARN_ADD_ERFOLG, MessageKeys.VERSTOSS_ADD_ERFOLG,
            MessageKeys.VERSTOSS_REMOVE_ERFOLG, MessageKeys.UNMUTE_ERFOLG, MessageKeys.PARDON_ERFOLG,
            MessageKeys.UNTIMEOUT_ERFOLG, MessageKeys.UNFREEZE_ERFOLG,
            MessageKeys.REPORT_ACCEPT_ERFOLG, MessageKeys.REPORT_CLOSE_ERFOLG);
    private final Map<String, PunishCommand> befehle = new ConcurrentHashMap<>();

    public void registriere(String name, PunishCommand befehl) {
        befehle.put(name, befehl);
    }

    /** Ausschließlich synchrone Leseoperationen. Freitext wird nie als Befehlszeile ausgeführt. */
    java.util.List<Protokoll.GuiZeile> auskunft(Player spieler, String ansicht, String wert) {
        String name = switch (ansicht) {
            case "Statistiken" -> "punish-stats";
            case "Systemdiagnose" -> "punish-diagnostics";
            case "Serverversionen" -> "punish-version";
            case "Zweitaccounts" -> "alts";
            default -> throw new IllegalArgumentException("Unbekannte Ansicht.");
        };
        String[] args = switch (name) {
            case "punish-stats" -> {
                if (!wert.matches("(7d|30d|all)( meine)?")) { throw new IllegalArgumentException("Zeitraum"); }
                yield wert.endsWith(" meine") ? new String[]{wert.split(" ")[0], spieler.getUsername()}
                        : new String[]{wert};
            }
            case "alts" -> {
                if (!wert.matches("[A-Za-z0-9_.]{1,16}")) { throw new IllegalArgumentException("Spieler"); }
                yield new String[]{wert};
            }
            default -> new String[0];
        };
        var original = new VelocitySender(spieler);
        var befehl = befehle.get(name);
        if (befehl == null || !befehl.sichtbarFuer(original) || !befehl.hatRecht(original, args)) {
            throw new IllegalArgumentException("Keine Berechtigung.");
        }
        var zeilen = new java.util.ArrayList<Protokoll.GuiZeile>();
        befehl.ausfuehren(new BefehlsSender() {
            @Override public void nachricht(Component nachricht) {
                String text = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                        .plainText().serialize(nachricht);
                if (!text.isBlank()) { zeilen.add(new Protokoll.GuiZeile("AUSKUNFT", text, "", "", "")); }
            }
            @Override public boolean hatRecht(String knoten) { return original.hatRecht(knoten); }
            @Override public boolean istSpieler() { return true; }
            @Override public UUID spielerUuid() { return original.spielerUuid(); }
            @Override public String name() { return original.name(); }
            @Override public String abstandsSchluessel() { return "dialog:" + spielerUuid(); }
        }, args);
        return zeilen;
    }

    static boolean aufhebung(String zeile) {
        return zeile.matches("(?:unmute|pardon|untimeout|unfreeze) [A-Za-z0-9_.]{1,16} --[^ ]+(?: -s)?")
                || zeile.matches("verstoss remove [A-Za-z0-9_.]{1,16} [1-9][0-9]*");
    }

    private static boolean erlaubt(String zeile, boolean gebunden) {
        if (zeile.isBlank() || zeile.length() > Protokoll.MAX_GUI_BEFEHL
                || zeile.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        if (gebunden) { return aufhebung(zeile); }
        String[] teile = zeile.split(" ");
        return switch (teile[0]) {
            case "ban", "mute", "timeout", "freeze" -> {
                if (teile.length < 5 || teile[2].length() > 32) { yield false; }
                var zeit = new TimeParser().parsen(teile[2]);
                yield zeit instanceof ParseResult.Geltzeit
                        || ("freeze".equals(teile[0]) && zeit instanceof ParseResult.Permanent);
            }
            case "kick", "permabann" -> teile.length >= 3;
            case "warn", "punish-note" -> teile.length >= 4 && "add".equals(teile[1]);
            case "verstoss" -> zeile.matches("verstoss add [A-Za-z0-9_.]{1,16} .+ level=(low|medium|high)( -s)?");
            case "reports" -> zeile.matches("reports (accept|deny|close) [1-9][0-9]*");
            case "punish-fall" -> zeile.matches("punish-fall (close|reopen) [1-9][0-9]*");
            default -> false;
        };
    }

    record Revision(UUID ziel, String zeile, BooleanSupplier unveraendert) { }

    enum Ergebnis { ERFOLG, ABGELEHNT, VERAENDERT, UNKLAR }

    Ergebnis ausfuehren(Player spieler, String zeile, Revision revision, IoExecutor io,
                        BooleanSupplier aktuell, ModerationsDienst moderation) {
        if (!erlaubt(zeile, revision != null) || !aktuell.getAsBoolean()) { return Ergebnis.ABGELEHNT; }
        String[] teile = zeile.split(" ", 2);
        var befehl = befehle.get(teile[0]);
        if (befehl == null || revision != null && !revision.zeile().equals(zeile)) {
            return Ergebnis.ABGELEHNT;
        }
        var original = new VelocitySender(spieler);
        var args = VelocityBefehle.zuArgs(original, teile[1], befehl);
        BooleanSupplier berechtigt = () -> aktuell.getAsBoolean() && original.hatRecht("punish.gui")
                && befehl.sichtbarFuer(original) && befehl.hatRecht(original, args)
                && (!zeile.endsWith(" -s") || original.hatRecht("punish.allow-silent-syntax"));
        if (!berechtigt.getAsBoolean()) { return Ergebnis.ABGELEHNT; }
        if ("punish-fall".equals(teile[0])) {
            if (moderation == null || !original.hatRecht("punish.fall.bearbeiten")) { return Ergebnis.ABGELEHNT; }
            long id = Long.parseLong(args[1]);
            boolean schliessen = "close".equals(args[0]);
            synchronized (moderation) {
                if (moderation.fall(id).geschlossen() == schliessen || !berechtigt.getAsBoolean()) {
                    return Ergebnis.VERAENDERT;
                }
                befehl.ausfuehren(original, args);
                return moderation.fall(id).geschlossen() == schliessen ? Ergebnis.ERFOLG : Ergebnis.ABGELEHNT;
            }
        }
        var sender = new Auftrag(original, berechtigt, revision, io);
        if (revision != null && !"verstoss".equals(teile[0])) {
            // Der gemeinsame Aufhebungsbefehl sucht das Ziel per UUID und schreibt unter
            // derselben Speichersperre wie der Vergleich mit der angezeigten Revision.
            args[0] = revision.ziel().toString();
            sender.ausfuehren(revision.ziel(), () -> befehl.ausfuehren(sender, args));
        } else {
            if (revision != null) { args[1] = revision.ziel().toString(); }
            befehl.ausfuehren(sender, args);
        }
        return sender.ergebnis();
    }

    private static final class Auftrag implements BefehlsSender, Protokoll.GuiRueckmeldung {
        private final VelocitySender original;
        private final BooleanSupplier berechtigt;
        private final Revision revision;
        private final IoExecutor io;
        private final CompletableFuture<Ergebnis> abschluss = new CompletableFuture<>();
        private volatile boolean wartet;

        Auftrag(VelocitySender original, BooleanSupplier berechtigt, Revision revision, IoExecutor io) {
            this.original = original;
            this.berechtigt = berechtigt;
            this.revision = revision;
            this.io = io;
        }

        @Override
        public void ausfuehren(UUID ziel, Runnable fortsetzung) {
            if (abschluss.isDone()) { return; }
            if (revision == null) {
                if (berechtigt.getAsBoolean()) { fortsetzung.run(); }
                else { abschluss.complete(Ergebnis.ABGELEHNT); }
            } else {
                SpeicherTransaktion.ausfuehren(io, () -> {
                    if (!abschluss.isDone() && berechtigt.getAsBoolean() && revision.ziel().equals(ziel)
                            && revision.unveraendert().getAsBoolean()) {
                        fortsetzung.run();
                    } else {
                        abschluss.complete(Ergebnis.VERAENDERT);
                    }
                    return null;
                });
            }
        }

        @Override
        public void meldung(String schluessel) {
            if (SpeicherTransaktion.verzoegere(() -> meldung(schluessel))) { return; }
            if (MessageKeys.SCHUTZ_PRUEFUNG_LAEUFT.equals(schluessel)) {
                wartet = true;
            } else if (ERFOLG.contains(schluessel)) {
                abschluss.complete(Ergebnis.ERFOLG);
            } else if (!MessageKeys.GRUND_GEKUERZT.equals(schluessel)) {
                abschluss.complete(Ergebnis.ABGELEHNT);
            }
        }

        Ergebnis ergebnis() {
            if (!wartet) { abschluss.complete(Ergebnis.UNKLAR); }
            return abschluss.completeOnTimeout(Ergebnis.UNKLAR, 8, TimeUnit.SECONDS).join();
        }

        @Override public void nachricht(Component nachricht) { original.nachricht(nachricht); }
        @Override public boolean hatRecht(String knoten) { return berechtigt.getAsBoolean() && original.hatRecht(knoten); }
        @Override public boolean istSpieler() { return true; }
        @Override public UUID spielerUuid() { return original.spielerUuid(); }
        @Override public String name() { return original.name(); }
        @Override public String herkunft() { return original.herkunft(); }
    }
}

package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.BridgeKonfiguration;
import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.net.Protokoll;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

abstract class DialogAnsicht {
    final Plugin plugin;
    final Player spieler;
    final KanalClient kanal;
    final BridgeKonfiguration config;
    private final String bindung;
    private final BooleanSupplier aktuell;
    private long generation;

    DialogAnsicht(Plugin plugin, Player spieler, KanalClient kanal, BridgeKonfiguration config,
                  String bindung, BooleanSupplier aktuell) {
        this.plugin = plugin;
        this.spieler = spieler;
        this.kanal = kanal;
        this.config = config;
        this.bindung = bindung;
        this.aktuell = aktuell;
    }

    abstract void haupt();

    boolean darf(String recht) {
        return GuiDatenDienst.hatRecht(spieler, "punish." + recht);
    }

    void fehler(String meldung, Runnable zurueck) {
        new Seite("Hinweis", zurueck).info(meldung).zeigen();
    }

    <T> void laden(Supplier<T> arbeit, Consumer<T> fertig, Runnable zurueck) {
        long stand = ++generation;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            T ergebnis;
            try {
                ergebnis = arbeit.get();
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(DialogAnsicht.class).warn("Dialoganfrage fehlgeschlagen.", e);
                ergebnis = null;
            }
            T wert = ergebnis;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (stand != generation || !aktuell.getAsBoolean()) { return; }
                if (wert == null) {
                    fehler("Proxy antwortet nicht. Vor einem neuen Versuch den Stand prüfen.", zurueck);
                } else {
                    fertig.accept(wert);
                }
            });
        });
    }

    void frage(String typ, String ziel, String extra, int nummer, Runnable zurueck,
               Consumer<Protokoll.GuiAntwort> fertig) {
        var a = new Protokoll.GuiAnfrage(kanal.naechsteGuiId(), spieler.getUniqueId(), typ, ziel, bindung, nummer, extra);
        laden(() -> kanal.frageGuiAn(a, 5000L), antwort -> {
            if (antwort.requestId() != a.requestId()) {
                fehler("Antwort passt nicht zur Anfrage.", zurueck);
            } else if (!antwort.erfolg() && !("Start".equals(ziel) && "Klassisch".equals(antwort.nachricht()))) {
                fehler(antwort.nachricht(), zurueck);
            } else {
                fertig.accept(antwort);
            }
        }, zurueck);
    }

    void bestaetigen(String titel, String details, Runnable zurueck, Runnable ausfuehren) {
        var s = new Seite(titel, zurueck).info(details);
        s.bestaetigungsfrist();
        s.knopf("Bestätigen", ausfuehren);
        s.knopf("Abbrechen", zurueck);
        s.zeigen();
    }

    final class Seite {
        private final Component titel;
        private final Runnable zurueck;
        private final List<DialogBody> inhalt = new ArrayList<>();
        private final List<DialogInput> felder = new ArrayList<>();
        private final List<ActionButton> knoepfe = new ArrayList<>();
        private final long stand = ++generation;
        private int frist = config.dialogZahl("sitzung.timeout-sekunden", 300, 30, 600);

        Seite(String titel, Runnable zurueck) {
            this(Component.text(titel), zurueck);
        }

        Seite(Component titel, Runnable zurueck) {
            this.titel = titel;
            this.zurueck = zurueck;
        }

        Seite info(String text) {
            if (!text.isBlank()) { info(Component.text(text)); }
            return this;
        }

        void info(Component text) {
            inhalt.add(DialogBody.plainMessage(text, 310));
        }

        void text(String id, String label, String wert, int max) {
            felder.add(DialogInput.text(id, 260, Component.text(label), true, wert, max,
                    max > 256 ? TextDialogInput.MultilineOptions.create(5, 65) : null));
        }

        void schalter(String id, String label, boolean wert) {
            felder.add(DialogInput.bool(id, Component.text(label), wert, "true", "false"));
        }

        void regler(String id, String label, int min, int max, int wert) {
            felder.add(DialogInput.numberRange(id, 260, Component.text(label), "options.generic_value",
                    min, max, (float) Math.clamp(wert, min, max), 1f));
        }

        void auswahl(String id, String label, List<String> optionen, String wert) {
            var liste = optionen.stream().distinct().map(e ->
                    SingleOptionDialogInput.OptionEntry.create(e, Component.text(e), e.equals(wert))).toList();
            felder.add(DialogInput.singleOption(id, 260, liste, Component.text(label), true));
        }

        void knopf(String label, Runnable klick) {
            eingabe(label, r -> klick.run());
        }

        void eingabe(String label, Consumer<DialogResponseView> klick) {
            String kurz = label.length() > 22 ? label.substring(0, 20) + "…" : label;
            knoepfe.add(ActionButton.create(Component.text(kurz), kurz.equals(label) ? null : Component.text(label),
                    150, aktion(klick)));
        }

        // Nur feste Aufrufe oder kontrollierte Proxy-Aktionen. Formulare laufen über den GUI-Tunnel.
        void befehl(String label, String befehl) {
            knoepfe.add(ActionButton.create(Component.text(label), Component.text("/" + befehl), 150,
                    DialogAction.staticAction(ClickEvent.runCommand("/" + befehl))));
        }

        private DialogAction aktion(Consumer<DialogResponseView> klick) {
            long ende = System.nanoTime() + Duration.ofSeconds(frist).toNanos();
            return DialogAction.customClick((antwort, wer) -> {
                if (wer != spieler || !plugin.isEnabled()) { return; }
                Bukkit.getScheduler().runTask(plugin, () -> {
                    // Nur der erste Klick aus dem aktuellen Dialog darf die Sitzung fortsetzen.
                    if (stand != generation || !aktuell.getAsBoolean()) { return; }
                    generation++;
                    if (System.nanoTime() - ende >= 0) {
                        fehler("Auswahl abgelaufen. Bitte erneut öffnen.", DialogAnsicht.this::haupt);
                        return;
                    }
                    try {
                        klick.accept(antwort);
                    } catch (IllegalArgumentException e) {
                        fehler("Ungültige Eingabe. Bitte Auswahl prüfen.", zurueck);
                    }
                });
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofSeconds(frist + 15L)).build());
        }

        void bestaetigungsfrist() {
            frist = config.dialogZahl("sitzung.bestaetigung-sekunden", 60, 10, 120);
            info("Bestätigung gilt " + frist + " Sekunden.");
        }

        void zeigen() {
            if (zurueck != null) {
                knopf("Zurück", zurueck);
                knopf("Zentrale", DialogAnsicht.this::haupt);
            }
            var basis = DialogBase.builder(titel).body(inhalt).inputs(felder).pause(false).build();
            var ende = ActionButton.create(Component.text("Schließen"), null, 150, aktion(r -> {}));
            spieler.showDialog(Dialog.create(f -> f.empty().base(basis)
                    .type(DialogType.multiAction(knoepfe, ende, 2))));
        }
    }

    static String text(DialogResponseView r, String feld) {
        return Objects.requireNonNullElse(r.getText(feld), "").strip();
    }

    static int zahl(DialogResponseView r, String feld) {
        Float n = r.getFloat(feld);
        if (n == null || !Float.isFinite(n) || n != n.intValue()) { throw new IllegalArgumentException(feld); }
        return n.intValue();
    }

    static boolean an(DialogResponseView r, String feld) {
        return Boolean.TRUE.equals(r.getBoolean(feld));
    }
}

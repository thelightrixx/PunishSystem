package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.BridgeKonfiguration;
import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.net.DialogProfil;
import de.lightrixx.punish.net.Protokoll.GuiAntwort;
import de.lightrixx.punish.net.Protokoll.GuiZeile;
import de.lightrixx.punish.util.MiniMessageUtil;
import io.papermc.paper.dialog.DialogResponseView;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static de.lightrixx.punish.net.Protokoll.*;

final class DialogZentrale extends DialogAnsicht {
    private final GuiDatenDienst daten;
    private final Runnable klassisch;
    private DialogProfil profil;
    private String suche = "";
    private String reports = "";
    private String filter = "";

    DialogZentrale(Plugin plugin, Player spieler, KanalClient kanal, GuiDatenDienst daten,
                   BridgeKonfiguration config, String bindung, BooleanSupplier aktuell, Runnable klassisch) {
        super(plugin, spieler, kanal, config, bindung, aktuell);
        this.daten = daten;
        this.klassisch = klassisch;
        profil = standard();
    }

    private DialogProfil standard() {
        String einheit = config.dialogText("strafen.standard-zeiteinheit", "Minuten");
        return new DialogProfil("Zentrale", DialogProfil.EINHEITEN.stream()
                .filter(einheit::equalsIgnoreCase).findFirst().orElse("Minuten"),
                config.dialogZahl("navigation.eintraege-pro-seite", 10, 3, 15),
                true, false, true, true, true, "Global");
    }

    private boolean aktiv(String bereich) {
        return config.dialogOption("hauptmenue.bereiche." + bereich);
    }

    void start(String ziel, boolean direkt, boolean dossier) {
        frage(GUI_ZENTRALE, "Start", "", 1, klassisch, a -> {
            if (!a.erfolg()) { klassisch.run(); return; }
            for (var z : a.eintraege()) {
                switch (z.typ()) {
                    case "PROFIL" -> { if (!z.meta().isEmpty()) { profil = DialogProfil.lesen(z.titel()); } }
                    case "REPORTS" -> reports = " (" + z.titel() + ")";
                    case "FILTER" -> filter = " (" + z.titel() + ")";
                    default -> { /* Andere Kategorien sind optional. */ }
                }
            }
            if (!direkt && profil.start().equals("Klassisch")) { klassisch.run(); }
            else if (dossier) { akte(ziel, this::haupt); }
            else if (!ziel.isBlank()) { suche = ziel; menue(); }
            else if (!direkt && profil.start().equals("Reports") && darf("reports") && aktiv("reports")) { reports(); }
            else if (!direkt && profil.start().equals("Fälle") && darf("fall") && aktiv("faelle")) { faelle(); }
            else { menue(); }
        });
    }

    @Override void haupt() {
        start("", true, false);
    }

    private void menue() {
        var mm = MiniMessageUtil.miniMessage();
        var s = new Seite(mm.deserialize(config.dialogText("hauptmenue.titel", "<red>PunishSystem")), null);
        s.info(mm.deserialize(config.dialogText("hauptmenue.untertitel", "<gray>Moderationszentrale")));
        if (aktiv("spielersuche")) {
            s.text("name", "Spielername", suche, 16);
            for (var art : DialogEntwurf.HAUPTAKTIONEN) {
                if (erlaubt(art)) {
                    s.eingabe(DialogEntwurf.label(art), r -> mitZiel(text(r, "name"),
                            ziel -> formular(ziel, art, this::menue)));
                }
            }
            s.eingabe("Spielerakte", r -> akte(text(r, "name"), this::menue));
            if (weitereAktionen() || darf("katalog")) {
                s.eingabe("Weitere Aktionen …", r -> mitZiel(text(r, "name"),
                        ziel -> aktionen(ziel, this::menue, true)));
            }
        }
        s.eingabe("Werkzeuge", r -> {
            if (aktiv("spielersuche") && config.dialogOption("navigation.spielerakte-beibehalten")) {
                suche = text(r, "name");
            }
            werkzeuge();
        });
        s.zeigen();
    }

    private void mitZiel(String name, Consumer<String> weiter) {
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
            fehler("Bitte einen Spielernamen eingeben.", this::menue);
            return;
        }
        if (config.dialogOption("navigation.spielerakte-beibehalten")) { suche = name; }
        frage(GUI_ZENTRALE, "Spieler", name, 1, this::menue, a -> {
            String ziel = a.eintraege().getFirst().titel();
            for (var z : a.eintraege()) {
                if (z.typ().equals("INFO") && !z.meta().isBlank()) {
                    var seite = new Seite(z.titel() + " · " + ziel, this::menue).info(z.details());
                    seite.knopf("Spielerakte", () -> akte(ziel, this::menue));
                    seite.knopf("Weiter", () -> weiter.accept(ziel));
                    seite.zeigen();
                    return;
                }
            }
            weiter.accept(ziel);
        });
    }

    private void werkzeuge() {
        var s = new Seite("Werkzeuge", this::menue);
        if (aktiv("reports") && darf("reports")) { s.knopf("Reports" + reports, this::reports); }
        if (aktiv("faelle") && darf("fall")) { s.knopf("Fälle", this::faelle); }
        if (aktiv("strafen") && darf("status")) { s.knopf("Aktive Strafen", this::strafen); }
        if (aktiv("chatfilter") && darf("chatfilter.pruefung")) { s.knopf("Chatfilter" + filter, this::filter); }
        if (aktiv("statistiken") && darf("stats")) { s.knopf("Statistiken", this::statistik); }
        if (aktiv("einstellungen")) { s.knopf("Einstellungen", () -> einstellungen(profil)); }
        if (aktiv("administration") && (darf("version") || darf("diagnostics") || darf("reload") || darf("update"))) {
            s.knopf("Administration", this::admin);
        }
        s.knopf("Klassisches Menü", klassisch);
        s.zeigen();
    }

    private void akte(String name, Runnable vorher) {
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) { fehler("Bitte einen Spielernamen eingeben.", vorher); return; }
        if (config.dialogOption("navigation.spielerakte-beibehalten")) { suche = name; }
        frage(GUI_ZENTRALE, "Spieler", name, 1, vorher, a -> {
            String ziel = a.eintraege().getFirst().titel();
            Runnable hier = () -> akte(ziel, vorher);
            var s = new Seite("Spielerakte · " + ziel, vorher);
            if (darf("status")) { s.info(a.nachricht()); }
            for (var z : a.eintraege()) {
                if (z.typ().equals("INFO")) { s.info(z.titel() + " · " + z.details()); }
            }
            if (java.util.Arrays.stream(GuiSitzung.Aktion.values()).anyMatch(this::erlaubt)) {
                s.knopf("Neue Aktion", () -> aktionen(ziel, hier, false));
            }
            if (darf("status")) { s.knopf("Strafen, Warns & Punkte", () -> liste(GUI_STATUS, ziel, "", hier)); }
            if (darf("history")) { s.knopf("Verlauf", () -> liste(GUI_HISTORY, ziel, "", hier)); }
            if (darf("note")) { s.knopf("Notizen", () -> liste(GUI_ZENTRALE, "Notizen", ziel, hier)); }
            if (darf("fall")) { s.knopf("Fälle", () -> liste(GUI_FAELLE, ziel, "", hier)); }
            if (darf("fall") && darf("fall.bearbeiten")) { s.knopf("Fall erstellen", () -> fallText("Erstellen", ziel, hier)); }
            if (darf("reports")) { s.knopf("Offene Reports", () -> liste(GUI_REPORTS, "", "ziel=" + ziel, hier)); }
            if (darf("katalog")) { s.knopf("Strafkatalog", () -> liste(GUI_STRAFKATALOG, ziel, "", hier)); }
            if (darf("chatfilter.pruefung")) { s.knopf("Chatfilter", () -> liste(GUI_PRUEFUNG, ziel, "", hier)); }
            if (darf("alts")) { s.knopf("Zweitaccounts", () -> liste(GUI_ZENTRALE, "Zweitaccounts", ziel, hier)); }
            s.zeigen();
        });
    }

    private void reports() {
        var s = new Seite("Reports", this::werkzeuge);
        s.knopf("Offen", () -> liste(GUI_REPORTS, "", "", this::reports));
        s.knopf("Meine Reports", () -> liste(GUI_REPORTS, "", "meine", this::reports));
        s.knopf("In Bearbeitung", () -> liste(GUI_REPORTS, "", "bearbeitung", this::reports));
        s.knopf("Abgeschlossen", () -> liste(GUI_REPORTS, "", "abgeschlossen", this::reports));
        s.zeigen();
    }

    private void faelle() {
        var s = new Seite("Moderationsfälle", this::werkzeuge);
        s.text("id", "Fallnummer", "", 18);
        s.eingabe("Suchen", r -> {
            String id = text(r, "id");
            if (!id.matches("[1-9][0-9]{0,17}")) { fehler("Fallnummer fehlt.", this::faelle); return; }
            frage(GUI_ZENTRALE, "Fall", id, 1, this::faelle,
                    a -> liste(GUI_FALL, a.eintraege().getFirst().meta(), id, this::faelle));
        });
        if (darf("fall.bearbeiten")) { s.knopf("Neuer Fall", () -> fallText("Erstellen", "", this::faelle)); }
        s.knopf("Offen", () -> liste(GUI_ZENTRALE, "Fälle", "offen", this::faelle));
        s.knopf("Geschlossen", () -> liste(GUI_ZENTRALE, "Fälle", "geschlossen", this::faelle));
        s.zeigen();
    }

    private void fallText(String art, String ziel, Runnable vorher) {
        boolean neu = art.equals("Erstellen");
        boolean beweis = art.equals("BEWEIS");
        var s = new Seite(neu ? "Fall erstellen" : "Fall #" + ziel, vorher);
        if (neu) { s.text("name", "Spielername", ziel, 16); }
        s.text("text", neu ? "Titel" : beweis ? "HTTPS-Link" : "Notiz", "", neu ? 256 : beweis ? 250 : 900);
        s.eingabe("Vorschau", r -> {
            String id = neu ? text(r, "name") : ziel;
            String inhalt = text(r, "text").replaceAll("\\R+", " ");
            if (inhalt.isBlank() || neu && !id.matches("[A-Za-z0-9_.]{1,16}")) {
                fehler("Bitte alle Felder ausfüllen.", vorher);
                return;
            }
            bestaetigen("Speichern · " + id, inhalt, vorher, () ->
                    frage(GUI_ZENTRALE, art, id + " " + inhalt, 1, vorher, a -> erfolg(a, vorher)));
        });
        s.zeigen();
    }

    private void strafen() {
        var s = new Seite("Aktive Strafen", this::werkzeuge);
        for (String art : List.of("Banns", "Mutes", "Timeouts", "Freezes")) {
            s.knopf(art, () -> liste(GUI_ZENTRALE, "Strafen", art, this::strafen));
        }
        s.zeigen();
    }

    private void filter() {
        var s = new Seite("Chatfilter", this::werkzeuge);
        s.knopf("Offene Prüfungen", () -> liste(GUI_ZENTRALE, "Prüfungen", "OFFEN", this::filter));
        s.knopf("Alle Treffer", () -> liste(GUI_ZENTRALE, "Prüfungen", "alle", this::filter));
        s.knopf("Fehlalarme", () -> liste(GUI_ZENTRALE, "Prüfungen", "FEHLALARM", this::filter));
        s.zeigen();
    }

    private void liste(String typ, String ziel, String extra, Runnable vorher) {
        seite(typ, ziel, extra, vorher, 1, 0);
    }

    private void seite(String typ, String ziel, String extra, Runnable vorher, int paket, int index) {
        frage(typ, ziel, extra, paket, vorher, a -> {
            var liste = a.eintraege();
            int schritt = profil.zeilen();
            int start = Math.min(index, Math.max(0, (liste.size() - 1) / schritt * schritt));
            int ende = Math.min(liste.size(), start + schritt);
            Runnable hier = () -> seite(typ, ziel, extra, vorher, a.seite(), start);
            var s = new Seite(typ.equals(GUI_REPORTS) ? "Reports" : a.nachricht(), vorher);
            if (liste.isEmpty()) { s.info("Keine Einträge."); }
            if (typ.equals(GUI_REPORT_INFO) && !liste.isEmpty()) {
                var report = liste.getFirst();
                s.info(report.titel() + "\n" + report.details());
                String name = report.titel().split(" ", 2)[1];
                s.knopf("Spielerakte", () -> akte(name, hier));
                if (darf("fall")) { s.knopf("Fälle", () -> liste(GUI_FAELLE, name, "", hier)); }
                if (darf("note")) { s.knopf("Notiz", () -> formular(name, GuiSitzung.Aktion.NOTE, hier)); }
                if (java.util.Arrays.stream(GuiSitzung.Aktion.values()).anyMatch(this::erlaubt)) {
                    s.knopf("Neue Aktion", () -> aktionen(name, hier, false));
                }
            } else if (typ.equals(GUI_FALL)) {
                s.info(ziel);
                s.knopf("Spielerakte", () -> akte(ziel, hier));
                if (darf("fall.bearbeiten")) {
                    s.knopf("Notiz", () -> fallText("NOTIZ", extra, hier));
                    s.knopf("Beweislink", () -> fallText("BEWEIS", extra, hier));
                }
            } else if (!liste.isEmpty()) {
                s.info(a.gesamt() + " Einträge" + (a.seiten() > 1 ? " · Abschnitt " + a.seite() + "/" + a.seiten() : ""));
            }
            for (var z : liste.subList(start, ende)) {
                if (typ.equals(GUI_REPORT_INFO) && z.typ().equals("REPORT")) { continue; }
                if (z.typ().equals("REPORT_AKTION") && z.aktion().isEmpty()) {
                    s.info(z.titel() + " · " + z.details());
                } else if (z.typ().equals("AUSKUNFT")) {
                    s.info(z.titel());
                } else if (typ.equals(GUI_REPORTS)) {
                    s.knopf(z.titel(), () -> liste(GUI_REPORT_INFO, "", z.meta(), hier));
                } else if (z.aktion().startsWith("gui:fall:")) {
                    s.knopf(z.titel(), () -> liste(GUI_FALL, z.meta(), z.aktion().substring(9), hier));
                } else if (z.typ().equals("STRAFE")) {
                    s.knopf(z.titel() + " · " + z.details(), () -> liste(GUI_STATUS, z.meta(), "", hier));
                } else if (z.typ().equals("REPORT_AKTION") || z.typ().equals("AKTION")) {
                    s.knopf(z.titel(), () -> bestaetigen(z.titel(), a.nachricht() + "\n" + z.details(), hier,
                            () -> sende(z.aktion(), "", hier)));
                } else {
                    s.knopf(z.titel(), () -> detail(z, hier));
                }
            }
            if (start > 0 || a.seite() > 1) {
                s.knopf("‹ Vorherige", () -> seite(typ, ziel, extra, vorher,
                        start > 0 ? a.seite() : a.seite() - 1, start > 0 ? start - schritt : Integer.MAX_VALUE));
            }
            if (ende < liste.size() || a.seite() < a.seiten()) {
                s.knopf("Nächste ›", () -> seite(typ, ziel, extra, vorher,
                        ende < liste.size() ? a.seite() : a.seite() + 1, ende < liste.size() ? ende : 0));
            }
            s.zeigen();
        });
    }

    private void detail(GuiZeile z, Runnable vorher) {
        var s = new Seite(z.titel(), vorher).info(z.details());
        if (z.aktion().startsWith(GuiMenues.AUFHEBEN) && darf(z.meta().split(" ", 2)[0])) {
            s.knopf("Aufheben", () -> bestaetigen("Aufheben?", z.details() + "\n/" + z.meta(), vorher,
                    () -> sende(z.meta(), z.aktion().substring(GuiMenues.AUFHEBEN.length()), vorher)));
        } else if (z.aktion().startsWith("punish-katalog ")) {
            s.befehl("Vorschlag im Chat", z.aktion());
        } else if (z.aktion().startsWith("chatfilter-pruefung info ")) {
            s.befehl("Prüfung im Chat", z.aktion());
            s.knopf("Spielerakte", () -> akte(z.meta(), vorher));
        }
        s.zeigen();
    }

    private void sende(String befehl, String revision, Runnable vorher) {
        frage(GUI_AKTION, revision, befehl, 1, vorher, a -> erfolg(a, vorher));
    }

    private void erfolg(GuiAntwort a, Runnable vorher) {
        if (profil.ton()) { spieler.playSound(spieler.getLocation(), "minecraft:entity.experience_orb.pickup", 0.4f, 1f); }
        new Seite("Gespeichert", vorher).info(a.nachricht()).zeigen();
    }

    private boolean erlaubt(GuiSitzung.Aktion art) {
        return !art.entstrafe() && GuiDatenDienst.hatRecht(spieler, art.permission());
    }

    private boolean weitereAktionen() {
        return java.util.Arrays.stream(GuiSitzung.Aktion.values())
                .anyMatch(art -> erlaubt(art) && !DialogEntwurf.HAUPTAKTIONEN.contains(art));
    }

    private void aktionen(String name, Runnable vorher, boolean weitere) {
        var s = new Seite((weitere ? "Weitere Aktionen · " : "Neue Aktion · ") + name, vorher);
        for (var art : GuiSitzung.Aktion.values()) {
            if (!erlaubt(art) || weitere && DialogEntwurf.HAUPTAKTIONEN.contains(art)) { continue; }
            s.knopf(DialogEntwurf.label(art), () -> formular(name, art, () -> aktionen(name, vorher, weitere)));
        }
        if (darf("katalog")) { s.knopf("Strafkatalog", () -> liste(GUI_STRAFKATALOG, name, "", vorher)); }
        s.zeigen();
    }

    private void formular(String name, GuiSitzung.Aktion art, Runnable vorher) {
        var d = new DialogEntwurf(name, art, profil.einheit());
        var id = spieler.getUniqueId();
        laden(() -> daten.ladeKatalog(id, art.befehl()), k -> {
            if (profil.bereich().equals("Aktueller Server") && art.brauchtScope()) {
                if (k.server().stream().noneMatch(n -> n.equalsIgnoreCase(config.serverName()))) {
                    fehler("Aktueller Server nicht im Katalog. Bitte Geltungsbereich prüfen.", vorher);
                    return;
                }
                d.eingabe.scope(ServerScope.server(config.serverName()).alsFlag());
            }
            bearbeiten(d, k, vorher, "");
        }, vorher);
    }

    private void bearbeiten(DialogEntwurf d, GuiDatenDienst.Katalog k, Runnable vorher, String hinweis) {
        var e = d.eingabe;
        var art = e.aktion();
        var s = new Seite(DialogEntwurf.label(art) + " · " + e.ziel(), vorher).info(hinweis);
        s.text("grund", art == GuiSitzung.Aktion.NOTE ? "Notiz" : "Grund", e.grund(), 120);
        var bereiche = new ArrayList<String>();
        bereiche.add("Global");
        k.server().stream().map(ServerScope::normalisiereServerName).filter(java.util.Objects::nonNull).forEach(bereiche::add);
        boolean freieZeit = art.brauchtDauer() && config.dialogOption("strafen.freie-zeiteingabe");
        if (art.brauchtDauer() && d.frei().isEmpty()) {
            s.regler("dauer", "Dauer", 1, DialogWerte.maximum(d.einheit()), d.wert());
            s.auswahl("einheit", "Einheit", DialogProfil.EINHEITEN, d.einheit());
        } else if (!d.frei().isEmpty()) {
            s.info("Freie Dauer: " + d.frei() + " · Ändern unter „Erweitert …“");
        }
        if (art.brauchtScope()) {
            s.auswahl("scope", "Gilt für", bereiche, DialogWerte.bereich(e.scope()));
        }
        if (art == GuiSitzung.Aktion.VERSTOSS) {
            if (k.stufen().isEmpty()) { fehler("Keine Verstoßstufen verfügbar.", vorher); return; }
            s.auswahl("level", "Stufe", k.stufen(), e.stufe());
        }
        if (e.silent()) { s.info("Stille Ausführung aktiviert"); }
        Runnable zurueck = () -> bearbeiten(d, k, vorher, "");
        s.eingabe("Vorschau", r -> {
            if (!auslesen(r, d, k, bereiche, vorher)) { return; }
            String fehler = d.pruefen();
            if (!fehler.isEmpty()) { bearbeiten(d, k, vorher, fehler); return; }
            vorschau(d, profil.details(), zurueck, vorher);
        });
        if (freieZeit || darf("allow-silent-syntax")) {
            s.eingabe("Erweitert …", r -> {
                if (auslesen(r, d, k, bereiche, vorher)) { erweitert(d, freieZeit, zurueck, ""); }
            });
        }
        var gruende = new java.util.LinkedHashSet<>(k.gruende());
        for (String vorlage : k.vorlagen().keySet()) {
            if (gruende.stream().noneMatch(vorlage::equalsIgnoreCase)) { gruende.add(vorlage); }
        }
        if (!gruende.isEmpty() && art != GuiSitzung.Aktion.NOTE) {
            s.eingabe("Gründe & Vorlagen", r -> {
                if (!auslesen(r, d, k, bereiche, vorher)) { return; }
                var auswahl = new Seite("Grund wählen", zurueck);
                for (String grund : gruende.stream().limit(50).toList()) {
                    String dauer = k.vorlagen().getOrDefault(grund.toLowerCase(java.util.Locale.ROOT), "");
                    String zeit = freieZeit && GuiSitzung.gueltigeDauer(art, dauer) ? dauer : "";
                    auswahl.knopf(grund + (zeit.isEmpty() ? "" : " · " + zeit), () -> {
                        d.vorlage(grund, zeit);
                        zurueck.run();
                    });
                }
                auswahl.zeigen();
            });
        }
        s.zeigen();
    }

    private boolean auslesen(DialogResponseView r, DialogEntwurf d, GuiDatenDienst.Katalog k,
                             List<String> bereiche, Runnable vorher) {
        var e = d.eingabe;
        var art = e.aktion();
        e.grund(text(r, "grund"));
        if (art.brauchtScope()) {
            String scope = text(r, "scope");
            if (!bereiche.contains(scope)) { throw new IllegalArgumentException("Server"); }
            e.scope(scope.equals("Global") ? "--global" : ServerScope.server(scope).alsFlag());
        }
        if (art == GuiSitzung.Aktion.VERSTOSS) {
            String stufe = text(r, "level");
            if (!k.stufen().contains(stufe) || !k.punkte().containsKey(stufe)) {
                fehler("Stufe nicht verfügbar. Katalog neu laden.", vorher);
                return false;
            }
            e.stufe(stufe, k.punkte().get(stufe));
        }
        if (art.brauchtDauer() && d.frei().isEmpty() && !d.regler(text(r, "einheit"), zahl(r, "dauer"))) {
            bearbeiten(d, k, vorher, "Der Wert war für die neue Einheit zu hoch. Bitte Dauer prüfen.");
            return false;
        }
        return true;
    }

    private void erweitert(DialogEntwurf d, boolean freieZeit, Runnable zurueck, String hinweis) {
        var s = new Seite("Erweitert · " + d.eingabe.ziel(), zurueck).info(hinweis);
        if (freieZeit) {
            s.info("Leer lassen, um den Schieberegler zu verwenden.");
            s.text("frei", "Freie Dauer (z. B. 1h30m)", d.frei(), 32);
        }
        if (darf("allow-silent-syntax")) { s.schalter("still", "Still ausführen", d.eingabe.silent()); }
        s.eingabe("Übernehmen", r -> {
            String frei = freieZeit ? text(r, "frei") : "";
            if (!frei.isBlank() && !GuiSitzung.gueltigeDauer(d.eingabe.aktion(), frei)) {
                erweitert(d, freieZeit, zurueck, "Ungültige Dauer. Beispiel: 1h30m");
                return;
            }
            d.freieZeit(frei);
            d.eingabe.silent(darf("allow-silent-syntax") && an(r, "still"));
            zurueck.run();
        });
        s.zeigen();
    }

    private void vorschau(DialogEntwurf d, boolean details, Runnable bearbeiten, Runnable vorher) {
        var e = d.eingabe;
        String zeile = e.baueZeile();
        String punkte = e.punkte() == null ? "" : e.punkte().toString();
        var s = new Seite("Aktion prüfen", null).info(d.vorschau(details));
        s.bestaetigungsfrist();
        s.knopf(DialogEntwurf.label(e.aktion()), () -> sende(zeile, punkte, vorher));
        s.knopf("Bearbeiten", bearbeiten);
        s.knopf(details ? "Befehl ausblenden" : "Befehl anzeigen",
                () -> vorschau(d, !details, bearbeiten, vorher));
        s.knopf("Abbrechen", vorher);
        s.zeigen();
    }

    private void einstellungen(DialogProfil p) {
        var s = new Seite("Persönliche Einstellungen", this::werkzeuge);
        s.auswahl("start", "Startseite", DialogProfil.START, p.start());
        s.auswahl("zeit", "Zeiteinheit", DialogProfil.EINHEITEN, p.einheit());
        s.auswahl("scope", "Gilt für", List.of("Global", "Aktueller Server"), p.bereich());
        s.regler("anzahl", "Einträge pro Seite", 3, 15, p.zeilen());
        s.schalter("ton", "Bestätigungston", p.ton());
        s.schalter("details", "Befehl in der Vorschau", p.details());
        s.schalter("reports", "Live-Meldungen zu Reports", p.reports());
        s.schalter("strafen", "Live-Meldungen zu Strafen", p.strafen());
        s.schalter("filter", "Live-Meldungen zum Chatfilter", p.filter());
        s.eingabe("Speichern", r -> {
            var neu = new DialogProfil(text(r, "start"), text(r, "zeit"), zahl(r, "anzahl"), an(r, "ton"),
                    an(r, "details"), an(r, "reports"), an(r, "strafen"), an(r, "filter"), text(r, "scope"));
            frage(GUI_ZENTRALE, "Speichern", neu.kodiert(), 1, this::haupt, a -> {
                profil = neu;
                erfolg(a, this::haupt);
            });
        });
        s.knopf("Standard laden", () -> einstellungen(standard()));
        s.zeigen();
    }

    private void statistik() {
        var s = new Seite("Statistiken", this::werkzeuge);
        for (String zeitraum : List.of("7d", "30d", "all")) {
            String label = zeitraum.equals("all") ? "Gesamt" : zeitraum;
            s.knopf("Meine · " + label, () -> liste(GUI_ZENTRALE, "Statistiken", zeitraum + " meine", this::statistik));
            s.knopf("Team · " + label, () -> liste(GUI_ZENTRALE, "Statistiken", zeitraum, this::statistik));
        }
        s.zeigen();
    }

    private void admin() {
        var s = new Seite("Administration", this::werkzeuge).info("Updates und Reload melden sich im Chat.");
        if (darf("version")) { s.knopf("Server & Versionen", () -> liste(GUI_ZENTRALE, "Serverversionen", "", this::admin)); }
        if (darf("diagnostics")) { s.knopf("Systemdiagnose", () -> liste(GUI_ZENTRALE, "Systemdiagnose", "", this::admin)); }
        if (darf("update")) {
            s.befehl("Update-Status", "punish-update status");
            s.befehl("Updates prüfen", "punish-update check");
        }
        if (darf("reload")) {
            s.knopf("Neu laden …", () -> {
                var frage = new Seite("Konfiguration neu laden?", this::admin);
                frage.info("Offene Menüs können ungültig werden.");
                frage.befehl("Neu laden", "punish-reload");
                frage.zeigen();
            });
        }
        s.zeigen();
    }
}

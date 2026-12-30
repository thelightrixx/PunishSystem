package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.BridgeKonfiguration;
import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.net.Protokoll;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class GuiManager {

    public enum Eingabe {
        SPIELER, GRUND, DAUER
    }

    private final Plugin plugin;
    private final KanalClient kanal;
    private final GuiDatenDienst daten;
    private final BridgeKonfiguration config;

    private record Dialog(Player spieler, GuiSitzung sitzung, Eingabe typ, long start,
                          java.util.concurrent.atomic.AtomicBoolean beansprucht) { }
    private record Herkunft(GuiMenues.Menue menue, int seite) { }
    private final Map<UUID, java.util.Deque<Herkunft>> rueckweg = new java.util.HashMap<>();
    private final Map<UUID, String> bindungen = new ConcurrentHashMap<>();
    private final Map<UUID, Long> laufend = new ConcurrentHashMap<>();

    private final Map<UUID, GuiSitzung> sitzungen = new ConcurrentHashMap<>();
    private final Map<UUID, Dialog> wartendeEingabe = new ConcurrentHashMap<>();
    private final Map<UUID, Long> letzteAnfrage = new ConcurrentHashMap<>();
    private final Map<UUID, Long> sitzungZeit = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> listenSeiten = new ConcurrentHashMap<>();
    private final Map<UUID, Long> rechteAnfragen = new ConcurrentHashMap<>();
    private final Map<UUID, Long> reportIds = new ConcurrentHashMap<>();
    private final Map<UUID, Long> fallIds = new ConcurrentHashMap<>();
    private static final long SITZUNG_TTL_MILLIS = 60L * 60L * 1000L;
    private static final long EINGABE_TTL_MILLIS = 60L * 1000L;

    public GuiManager(Plugin plugin, KanalClient kanal, BridgeKonfiguration config, GuiDatenDienst daten) {
        this.plugin = Objects.requireNonNull(plugin, "Das Plugin darf nicht null sein.");
        this.kanal = Objects.requireNonNull(kanal, "Der Kanal darf nicht null sein.");
        this.config = Objects.requireNonNull(config, "Die Konfiguration darf nicht null sein.");
        this.daten = Objects.requireNonNull(daten, "Der Datendienst darf nicht null sein.");
        GuiMenues.setTitelPrefix(config.guiTitel());
    }

    /** Nach erfolgreicher Übernahme der Konfiguration auf dem Serverthread aufrufen. */
    public void konfigurationGeaendert() {
        daten.invalideKatalog();
        GuiMenues.setTitelPrefix(config.guiTitel());
        rechteAnfragen.clear();
        bindungen.clear();
        for (UUID uuid : List.copyOf(sitzungen.keySet())) {
            sitzungSchliessen(uuid);
            Player online = Bukkit.getPlayer(uuid);
            if (online != null && online.getOpenInventory().getTopInventory().getHolder() instanceof GuiMenues.GuiHolder) {
                online.closeInventory();
                online.sendMessage(prefixHinweis("Konfiguration geändert. Bitte Menü neu öffnen.", NamedTextColor.YELLOW));
            }
        }
    }

    public GuiSitzung sitzung(Player spieler) {
        UUID uuid = spieler.getUniqueId();
        Long angelegt = sitzungZeit.get(uuid);
        long jetzt = System.currentTimeMillis();
        if (angelegt != null && jetzt - angelegt > SITZUNG_TTL_MILLIS) {
            sitzungSchliessen(uuid);
        }
        sitzungZeit.put(uuid, jetzt);
        return sitzungen.computeIfAbsent(uuid, k -> {
            sitzungZeit.put(k, System.currentTimeMillis());
            return new GuiSitzung();
        });
    }

    public boolean wartetAufEingabe(Player spieler) {
        return spieler != null && wartendeEingabe.containsKey(spieler.getUniqueId());
    }

    public void sitzungSchliessen(UUID uuid) {
        if (uuid == null) {
            return;
        }
        sitzungen.remove(uuid);
        wartendeEingabe.remove(uuid);
        letzteAnfrage.remove(uuid);
        sitzungZeit.remove(uuid);
        bindungen.remove(uuid);
        laufend.remove(uuid);
        rueckweg.remove(uuid);
        listenSeiten.remove(uuid);
        reportIds.remove(uuid);
        fallIds.remove(uuid);
        rechteAnfragen.remove(uuid);
        GuiDatenDienst.verwerfeRechte(uuid);
    }

    public boolean darfOeffnen(Player spieler) {
        return GuiDatenDienst.hatRecht(spieler, "punish.gui");
    }

    public void zentrale(Player spieler, String ziel, boolean erzwingen) {
        oeffneDialog(spieler, ziel, erzwingen, false);
    }

    public void spielerakte(Player spieler, String ziel) {
        oeffneDialog(spieler, ziel, false, true);
    }

    private void oeffneDialog(Player spieler, String ziel, boolean erzwingen, boolean akte) {
        pruefeRechteUndOeffne(spieler, () -> {
            Runnable klassisch = () -> {
                if (ziel.isBlank()) { starteNeu(spieler, null); }
                else { oeffneDossier(spieler, ziel, 1); }
            };
            if (!config.dialogOption("aktiviert") || "klassisch".equalsIgnoreCase(config.dialogText("modus", "automatisch"))
                    || !DialogWerte.unterstuetzt(Bukkit.getMinecraftVersion())) {
                klassisch.run();
                return;
            }
            var id = spieler.getUniqueId();
            var bindung = bindungen.get(id);
            try {
                new DialogZentrale(plugin, spieler, kanal, daten, config, bindung,
                        () -> bindung.equals(bindungen.get(id)) && Bukkit.getPlayer(id) == spieler,
                        klassisch).start(ziel, erzwingen, akte);
            } catch (LinkageError e) {
                org.slf4j.LoggerFactory.getLogger(GuiManager.class).warn("Dialog-API fehlt, öffne Inventar.", e);
                klassisch.run();
            }
        });
    }

    public void pruefeRechteUndOeffne(Player spieler, Runnable oeffnen) {
        UUID uuid = spieler.getUniqueId();
        long anfrage = kanal.naechsteGuiId();
        if (rechteAnfragen.putIfAbsent(uuid, anfrage) != null) {
            return;
        }
        wartendeEingabe.remove(uuid);
        String bindung = Protokoll.GUI_VERSION + ":" + UUID.randomUUID();
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                java.util.Set<String> rechte;
                try {
                    rechte = daten.ladeRechte(uuid, bindung);
                } catch (Exception e) {
                    org.slf4j.LoggerFactory.getLogger(GuiManager.class)
                            .debug("GUI-Rechteabfrage fehlgeschlagen.", e);
                    rechte = null;
                }
                var bestaetigteRechte = rechte;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!rechteAnfragen.remove(uuid, anfrage) || !spieler.isOnline() || Bukkit.getPlayer(uuid) != spieler) {
                        return;
                    }
                    sitzungSchliessen(uuid);
                    if (bestaetigteRechte == null) {
                        spieler.sendMessage(prefixHinweis("Proxy antwortet nicht. Verbindung und Version prüfen.",
                                NamedTextColor.RED));
                        return;
                    }
                    GuiDatenDienst.setzeRechte(uuid, bestaetigteRechte);
                    if (!darfOeffnen(spieler)) {
                        spieler.sendMessage(prefixHinweis(
                                "Keine GUI-Berechtigung vom Proxy bestätigt.", NamedTextColor.RED));
                        return;
                    }
                    bindungen.put(uuid, bindung);
                    oeffnen.run();
                });
            });
        } catch (Exception e) {
            rechteAnfragen.remove(uuid, anfrage);
            org.slf4j.LoggerFactory.getLogger(GuiManager.class)
                    .warn("GUI-Rechteabfrage konnte nicht geplant werden.", e);
        }
    }

    public void oeffneHaupt(Player spieler) {
        oeffneHaupt(spieler, null);
    }

    public void oeffneHaupt(Player spieler, String startZiel) {
        wartendeEingabe.remove(spieler.getUniqueId());
        rueckweg.remove(spieler.getUniqueId());
        GuiSitzung sitzung = sitzung(spieler);
        if (startZiel != null) {
            if (!startZiel.isBlank()) {
                sitzung.ziel(startZiel);
                if (sitzung.aktion() == null) {
                    sitzung.schritt(GuiSitzung.Schritt.AKTION);
                }
            } else {
                sitzung.ziel("");
            }
        }
        spieler.openInventory(Objects.requireNonNull(GuiMenues.haupt(sitzung, darfAlts(spieler)), "Inventar"));
    }

    public void starteNeu(Player spieler, String startZiel) {
        UUID uuid = spieler.getUniqueId();
        wartendeEingabe.remove(uuid);
        rueckweg.remove(uuid);
        sitzungen.remove(uuid);
        GuiSitzung sitzung = sitzung(spieler);
        if (startZiel != null && !startZiel.isBlank()) {
            sitzung.ziel(startZiel);
            sitzung.schritt(GuiSitzung.Schritt.AKTION);
        }
        spieler.openInventory(Objects.requireNonNull(GuiMenues.haupt(sitzung, darfAlts(spieler)), "Inventar"));
    }

    public void oeffneSpieler(Player spieler, int seite) {
        List<String> alle = onlineNamen();
        int proSeite = 45;
        int seiten = Math.max(1, (alle.size() + proSeite - 1) / proSeite);
        int sicher = Math.min(Math.max(1, seite), seiten);
        sitzung(spieler).seite(sicher);
        int von = (sicher - 1) * proSeite;
        int bis = Math.min(von + proSeite, alle.size());
        List<String> teil = von < bis ? alle.subList(von, bis) : List.of();
        boolean mehr = sicher < seiten;
        spieler.openInventory(Objects.requireNonNull(GuiMenues.spieler(teil, sicher, mehr), "Inventar"));
    }

    public void oeffneAktion(Player spieler) {
        spieler.openInventory(Objects.requireNonNull(GuiMenues.aktion(spieler), "Inventar"));
    }

    public void oeffneGrund(Player spieler) {
        oeffneKatalog(spieler, GuiMenues.Menue.GRUND, 1);
    }

    public void oeffneDauer(Player spieler) {
        oeffneKatalog(spieler, GuiMenues.Menue.DAUER, 1);
    }

    public void oeffneScope(Player spieler) {
        oeffneKatalog(spieler, GuiMenues.Menue.SCOPE, 1);
    }

    private void oeffneKatalog(Player spieler, GuiMenues.Menue menue, int seite) {
        var sitzung = sitzung(spieler);
        var aktion = sitzung.aktion();
        String befehl = menue == GuiMenues.Menue.SCOPE || aktion == null ? "" : aktion.befehl();
        var katalog = daten.katalogWennFrisch(befehl);
        boolean lokal = katalog == null;
        if (lokal) { katalog = daten.katalogLokal(befehl); }
        var inventar = switch (menue) {
            case GRUND -> GuiMenues.grund(katalog.gruende(), katalog.vorlagen(), seite, lokal);
            case DAUER -> {
                List<String> dauern = new ArrayList<>(katalog.dauern());
                String empfohlen = katalog.vorlagen().get(sitzung.grund().toLowerCase(java.util.Locale.ROOT));
                if (empfohlen != null && dauern.remove(empfohlen)) { dauern.addFirst(empfohlen); }
                yield GuiMenues.dauer(sitzung, dauern, katalog.punkte(), seite, lokal);
            }
            case SCOPE -> GuiMenues.scope(katalog.server(), seite, lokal);
            default -> throw new IllegalArgumentException("Unbekanntes Katalogmenü.");
        };
        spieler.openInventory(Objects.requireNonNull(inventar));
        if (!lokal) { return; }
        UUID uuid = spieler.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            daten.ladeKatalog(uuid, befehl);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (Bukkit.getPlayer(uuid) == spieler && sitzungen.get(uuid) == sitzung
                        && sitzung.aktion() == aktion && inventar.equals(spieler.getOpenInventory().getTopInventory())
                        && daten.katalogWennFrisch(befehl) != null) {
                    oeffneKatalog(spieler, menue, seite);
                }
            });
        });
    }

    public void oeffneBestaetigen(Player spieler) {
        spieler.openInventory(Objects.requireNonNull(GuiMenues.bestaetigen(sitzung(spieler), darfSilent(spieler)), "Inventar"));
    }

    public static boolean darfSilent(Player spieler) {
        if (spieler == null) {
            return false;
        }
        return GuiDatenDienst.hatRecht(spieler, "punish.allow-silent-syntax");
    }

    public static boolean darfAlts(Player spieler) {
        if (spieler == null) {
            return false;
        }
        return GuiDatenDienst.hatRecht(spieler, "punish.alts");
    }

    public void oeffneStatus(Player spieler, int seite) {
        ladeUndOeffne(spieler, GuiMenues.Menue.STATUS, "Status", Protokoll.GUI_STATUS, seite);
    }

    public void oeffneHistory(Player spieler, int seite) {
        ladeUndOeffne(spieler, GuiMenues.Menue.HISTORY, "History", Protokoll.GUI_HISTORY, seite);
    }

    public void oeffneReports(Player spieler, int seite) {
        reportIds.remove(spieler.getUniqueId());
        ladeUndOeffne(spieler, GuiMenues.Menue.REPORTS, "Reports", Protokoll.GUI_REPORTS, seite);
    }

    public void oeffneDossier(Player spieler, int seite) {
        ladeUndOeffne(spieler, GuiMenues.Menue.DOSSIER, "Dossier", Protokoll.GUI_DOSSIER, seite);
    }

    public void oeffneDossier(Player spieler, String ziel, int seite) {
        if (spieler == null) {
            return;
        }
        if (ziel != null && !ziel.isBlank()) {
            sitzung(spieler).ziel(ziel.trim());
        }
        oeffneDossier(spieler, seite);
    }

    public void oeffneReportInfo(Player spieler, long id) {
        if (spieler == null || id <= 0L) {
            return;
        }
        reportIds.put(spieler.getUniqueId(), id);
        ladeUndOeffne(spieler, GuiMenues.Menue.REPORT_DETAIL, "Report #" + id,
                Protokoll.GUI_REPORT_INFO, 1, String.valueOf(id));
    }

    private void ladeUndOeffne(Player spieler, GuiMenues.Menue menue, String kopf,
                               String typ, int seite) {
        String extra = typ.equals(Protokoll.GUI_REPORTS) ? "offen" : "";
        ladeUndOeffne(spieler, menue, kopf, typ, seite, extra);
    }

    private void ladeUndOeffne(Player spieler, GuiMenues.Menue menue, String kopf,
                               String typ, int seite, String extra) {
        GuiSitzung sitzung = sitzung(spieler);
        boolean global = menue == GuiMenues.Menue.REPORTS || menue == GuiMenues.Menue.REPORT_DETAIL;
        String ziel = global ? "" : sitzung.ziel();
        if (!global && ziel.isBlank()) {
            spieler.sendMessage(prefixHinweis("Erst einen Spieler wählen.", NamedTextColor.YELLOW));
            return;
        }
        UUID uuid = spieler.getUniqueId();
        listenSeiten.remove(uuid);
        int seiteKopie = Math.max(1, seite);
        String extraKopie = extra == null ? "" : extra;
        long detailId = 0L;
        if (menue == GuiMenues.Menue.REPORT_DETAIL) {
            try {
                detailId = Long.parseLong(extraKopie.trim());
            } catch (NumberFormatException e) {
                org.slf4j.LoggerFactory.getLogger(GuiManager.class).debug("Ungültige Report-ID.", e);
            }
        }
        long detailIdKopie = detailId;
        sitzung.seite(seiteKopie);
        long anfrageId;
        try {
            anfrageId = kanal.naechsteGuiId();
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(GuiManager.class).warn("GUI-Anfrage konnte nicht angelegt werden.", e);
            return;
        }
        letzteAnfrage.put(uuid, anfrageId);
        String bindung = bindungen.getOrDefault(uuid, "");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Protokoll.GuiAntwort antwort;
            try {
                var anfrage = new Protokoll.GuiAnfrage(anfrageId, uuid, typ, ziel, bindung, seiteKopie, extraKopie);
                antwort = kanal.frageGuiAn(anfrage, 4000L);
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(GuiManager.class).debug("GUI-Liste {} fehlgeschlagen.", typ, e);
                antwort = null;
            }
            Protokoll.GuiAntwort versand = antwort;
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    Long aktuell = letzteAnfrage.get(uuid);
                    if (aktuell == null || aktuell != anfrageId) {
                        return;
                    }
                    Player online = Bukkit.getPlayer(uuid);
                    if (online != spieler || sitzungen.get(uuid) != sitzung
                            || versand != null && versand.requestId() != anfrageId) {
                        return;
                    }
                    var offenes = online.getOpenInventory().getTopInventory().getHolder();
                    if (!(offenes instanceof GuiMenues.GuiHolder holder) || holder.menue() != menue) {
                        return;
                    }
                    if (versand != null && versand.erfolg()) {
                        listenSeiten.put(uuid, Math.max(1, versand.seiten()));
                        sitzung.seite(versand.seite());
                    }
                    Inventory inv = menue == GuiMenues.Menue.REPORT_DETAIL
                            ? GuiMenues.reportDetail(versand, detailIdKopie)
                            : GuiMenues.liste(menue, kopf + (ziel.isBlank() ? "" : " " + ziel), versand);
                    online.openInventory(Objects.requireNonNull(inv, "Inventar"));
                } catch (Exception e) {
                    org.slf4j.LoggerFactory.getLogger(GuiManager.class).trace("GUI-Liste konnte nicht geöffnet werden.", e);
                }
            });
        });
        try {
            Inventory ladeInv = menue == GuiMenues.Menue.REPORT_DETAIL
                    ? GuiMenues.reportDetail(new Protokoll.GuiAntwort(1L, true, "", 1, 1, 0, List.of(
                            new Protokoll.GuiZeile("INFO", "Lade vom Proxy …", "Bitte kurz warten.", "", ""))), detailIdKopie)
                    : GuiMenues.liste(menue, kopf + " lädt …",
                            new Protokoll.GuiAntwort(1L, true, "", 1, 1, 0, List.of(
                                    new Protokoll.GuiZeile("INFO", "Lade vom Proxy …", "Bitte kurz warten.", "", ""))));
            spieler.openInventory(Objects.requireNonNull(ladeInv, "Inventar"));
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(GuiManager.class).trace("Lade-Menü konnte nicht geöffnet werden.", e);
        }
    }

    private boolean verweigertOhneGuiRecht(Player spieler) {
        boolean darf;
        try {
            darf = darfOeffnen(spieler);
        } catch (Exception e) {
            darf = false;
        }
        if (!darf) {
            try {
                spieler.closeInventory();
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(GuiManager.class).trace("GUI konnte nicht geschlossen werden.", e);
            }
            try {
                spieler.sendMessage(prefixHinweis("Dazu hast du keine Berechtigung (punish.gui).", NamedTextColor.RED));
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(GuiManager.class).trace("GUI-Hinweis konnte nicht gesendet werden.", e);
            }
            return true;
        }
        return false;
    }

    void klickNaechsterTick(Player spieler, Inventory inventar, GuiMenues.GuiHolder holder, int slot) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (spieler.isOnline() && inventar.equals(spieler.getOpenInventory().getTopInventory())) {
                try {
                    klick(spieler, holder, slot);
                } catch (Exception e) {
                    org.slf4j.LoggerFactory.getLogger(GuiManager.class).warn("GUI-Klick fehlgeschlagen.", e);
                }
            }
        });
    }

    public boolean klick(Player spieler, GuiMenues.GuiHolder holder, int slot) {
        if (spieler == null || holder == null) {
            return false;
        }
        if (laufend.containsKey(spieler.getUniqueId())) { return true; }
        GuiSitzung sitzung = sitzung(spieler);
        if (holder.menue() == GuiMenues.Menue.GRUND || holder.menue() == GuiMenues.Menue.SCOPE
                || holder.menue() == GuiMenues.Menue.DAUER) {
            int ende = holder.menue() == GuiMenues.Menue.GRUND ? 54 : 27;
            if (slot == ende - 3 || slot == ende - 1) {
                int seite = holder.seite() + (slot == ende - 3 ? -1 : 1);
                if (seite >= 1 && seite <= holder.seiten()) { oeffneKatalog(spieler, holder.menue(), seite); }
                return true;
            }
        }
        switch (holder.menue()) {
            case HAUPT -> klickHaupt(spieler, sitzung, slot);
            case SPIELER -> klickSpieler(spieler, sitzung, slot);
            case AKTION -> klickAktion(spieler, sitzung, slot);
            case GRUND -> klickGrund(spieler, sitzung, slot);
            case DAUER -> klickDauer(spieler, sitzung, slot);
            case SCOPE -> klickScope(spieler, sitzung, slot);
            case AUFHEBEN -> klickAufheben(spieler, holder, slot);
            case BESTAETIGEN -> klickBestaetigen(spieler, sitzung, slot);
            case REPORT_DETAIL -> klickReportDetail(spieler, slot);
            case STATUS, HISTORY, REPORTS, DOSSIER, FAELLE, FALL, STRAFKATALOG, PRUEFUNG ->
                    klickListe(spieler, sitzung, slot, holder);
        }
        return true;
    }

    private void klickHaupt(Player spieler, GuiSitzung sitzung, int slot) {
        if (verweigertOhneGuiRecht(spieler)) {
            return;
        }
        switch (slot) {
            case 10 -> oeffneSpieler(spieler, 1);
            case 11 -> oeffneAktion(spieler);
            case 12 -> {
                if (sitzung.aktion() != null && sitzung.aktion().brauchtGrund()) { oeffneGrund(spieler); }
                else { spieler.sendMessage(prefixHinweis("Wähle zuerst eine Aktion mit Grund.", NamedTextColor.YELLOW)); }
            }
            case 13 -> {
                if (sitzung.aktion() != null && (sitzung.aktion().brauchtDauer()
                        || sitzung.aktion() == GuiSitzung.Aktion.VERSTOSS)) { oeffneDauer(spieler); }
                else { spieler.sendMessage(prefixHinweis("Wähle eine Aktion mit Dauer oder Stufe.", NamedTextColor.YELLOW)); }
            }
            case 14 -> {
                if (sitzung.aktion() != null && !sitzung.aktion().brauchtScope()) {
                    spieler.sendMessage(prefixHinweis("Diese Aktion gilt immer netzwerkweit; ein Scope wird nicht verwendet.",
                            NamedTextColor.YELLOW));
                } else {
                    oeffneScope(spieler);
                }
            }
            case 15 -> {
                if (sitzung.bereitZumSenden()) {
                    oeffneBestaetigen(spieler);
                } else {
                    spieler.sendMessage(prefixHinweis("Noch nicht komplett – wähle Spieler, Aktion, Grund und Dauer.", NamedTextColor.YELLOW));
                }
            }
            case 20 -> oeffneStatus(spieler, 1);
            case 21 -> {
                if (!darfAlts(spieler)) {
                    spieler.sendMessage(prefixHinweis("Dazu hast du keine Berechtigung (punish.alts).", NamedTextColor.RED));
                } else if (sitzung.ziel().isBlank()) {
                    spieler.sendMessage(prefixHinweis("Erst einen Spieler wählen.", NamedTextColor.YELLOW));
                } else {
                    try {
                        kanal.sendeBefehl(spieler.getUniqueId(), "alts " + sitzung.ziel().trim());
                        spieler.closeInventory();
                        spieler.sendMessage(prefixHinweis(Component.text().append(Component.text("Alts für ", NamedTextColor.GREEN))
                                .append(Component.text(sitzung.ziel().trim(), NamedTextColor.WHITE))
                                .append(Component.text(" (Antwort kommt über den Proxy-Chat)", NamedTextColor.GRAY)).build()));
                    } catch (Exception e) {
                        spieler.sendMessage(prefixHinweis("Proxy nicht erreichbar. Verbindung und Diagnose prüfen.", NamedTextColor.RED));
                    }
                }
            }
            case 22 -> oeffneHistory(spieler, 1);
            case 24 -> oeffneReports(spieler, 1);
            case 26 -> {
                sitzungSchliessen(spieler.getUniqueId());
                spieler.closeInventory();
            }
            default -> {
            }
        }
    }

    private void klickSpieler(Player spieler, GuiSitzung sitzung, int slot) {
        var inv = spieler.getOpenInventory().getTopInventory();
        if (slot >= 0 && slot < 45) {
            try {
                var stack = inv.getItem(slot);
                if (stack != null && stack.getItemMeta() != null) {
                    String name = klartext(stack.getItemMeta().displayName());
                    if (name != null && !name.isBlank()) {
                        sitzung.ziel(name.trim());
                        sitzung.schritt(GuiSitzung.Schritt.AKTION);
                        oeffneHaupt(spieler);
                    }
                }
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(GuiManager.class).trace("Spieler-Klick übersprungen.", e);
            }
            return;
        }
        if (slot == 45) {
            int seite = sitzung.seite();
            if (seite > 1) {
                oeffneSpieler(spieler, seite - 1);
            } else {
                oeffneHaupt(spieler);
            }
        } else if (slot == 48) {
            warteAufChat(spieler, Eingabe.SPIELER);
        } else if (slot == 49) {
            oeffneHaupt(spieler);
        } else if (slot == 53) {
            try {
                if (inv.getItem(53) == null) {
                    return;
                }
            } catch (Exception e) {
                return;
            }
            oeffneSpieler(spieler, sitzung.seite() + 1);
        }
    }

    private void klickAktion(Player spieler, GuiSitzung sitzung, int slot) {
        if (verweigertOhneGuiRecht(spieler)) {
            return;
        }
        if (slot == 22) {
            oeffneHaupt(spieler);
            return;
        }
        GuiSitzung.Aktion[] alle = GuiSitzung.Aktion.values();
        int index = slot - 7;
        if (index < 0 || index >= alle.length) {
            return;
        }
        var aktion = alle[index];
        if (!GuiDatenDienst.hatRecht(spieler, aktion.permission())) {
            spieler.sendMessage(prefixHinweis(
                    "Dazu fehlt dir das Recht " + aktion.permission() + ".", NamedTextColor.RED));
            return;
        }
        sitzung.aktion(aktion);
        sitzung.schritt(aktion.brauchtGrund() ? GuiSitzung.Schritt.GRUND
                : aktion.brauchtDauer() ? GuiSitzung.Schritt.DAUER
                : aktion.brauchtScope() ? GuiSitzung.Schritt.SCOPE : GuiSitzung.Schritt.BESTAETIGEN);
        if (aktion.brauchtGrund()) {
            oeffneGrund(spieler);
        } else if (aktion.brauchtDauer()) {
            oeffneDauer(spieler);
        } else if (aktion.brauchtScope()) {
            oeffneScope(spieler);
        } else {
            oeffneBestaetigen(spieler);
        }
    }

    private void klickGrund(Player spieler, GuiSitzung sitzung, int slot) {
        if (slot == 45) {
            oeffneHaupt(spieler);
            return;
        }
        if (slot == 49) {
            warteAufChat(spieler, Eingabe.GRUND);
            return;
        }
        String grund = aktionFuerSlot(spieler, slot);
        if (GuiSitzung.gueltigerGrund(grund)) {
            sitzung.grund(grund);
            var aktion = sitzung.aktion();
            if (aktion != null && (aktion.brauchtDauer() || aktion == GuiSitzung.Aktion.VERSTOSS)) {
                oeffneDauer(spieler);
            } else if (aktion != null && !aktion.brauchtScope()) {
                oeffneBestaetigen(spieler);
            } else {
                oeffneScope(spieler);
            }
        }
    }

    private void klickDauer(Player spieler, GuiSitzung sitzung, int slot) {
        if (slot == 22) {
            oeffneHaupt(spieler);
            return;
        }
        if (sitzung.aktion() == GuiSitzung.Aktion.VERSTOSS) {
            String stufe = aktionFuerSlot(spieler, slot);
            if (stufe != null) {
                var katalog = daten.katalogWennFrisch(sitzung.aktion().befehl());
                Integer punkte = katalog == null ? null : katalog.punkte().get(stufe);
                if (punkte == null) {
                    spieler.sendMessage(prefixHinweis("Punkte beim Proxy neu laden.", NamedTextColor.YELLOW));
                    oeffneDauer(spieler);
                    return;
                }
                sitzung.stufe(stufe, punkte);
                oeffneBestaetigen(spieler);
            }
            return;
        }
        if (slot == 13) {
            warteAufChat(spieler, Eingabe.DAUER);
            return;
        }
        String dauer = aktionFuerSlot(spieler, slot);
        if (GuiSitzung.gueltigeDauer(sitzung.aktion(), dauer)) {
            sitzung.dauer(dauer);
            oeffneScope(spieler);
        }
    }

    private void klickScope(Player spieler, GuiSitzung sitzung, int slot) {
        if (slot == 22) {
            oeffneHaupt(spieler);
            return;
        }
        String kandidat = slot == 11 ? "--global" : aktionFuerSlot(spieler, slot);
        if (kandidat == null) { return; }
        if (!istGueltigerScope(kandidat)) {
            spieler.sendMessage(prefixHinweis("Bitte einen aktuellen Server wählen.", NamedTextColor.YELLOW));
            oeffneScope(spieler);
            return;
        }
        sitzung.scope(kandidat);
        oeffneBestaetigen(spieler);
    }

    private boolean istGueltigerScope(String kandidat) {
        if (kandidat == null || kandidat.isBlank()) {
            return false;
        }
        String norm = kandidat.trim();
        if (norm.equalsIgnoreCase("--global") || norm.equalsIgnoreCase("--unbekannt")) {
            return true;
        }
        if (norm.startsWith("--")) {
            String name = norm.toLowerCase(java.util.Locale.ROOT).startsWith("--server=")
                    ? norm.substring("--server=".length()) : norm.substring(2);
            String normalisiert = de.lightrixx.punish.model.ServerScope.normalisiereServerName(name);
            if (normalisiert == null) {
                return false;
            }
            try {
                var katalog = daten.katalogWennFrisch("");
                if (katalog == null) {
                    katalog = daten.katalogLokal();
                }
                for (String server : katalog.server()) {
                    if (normalisiert.equals(de.lightrixx.punish.model.ServerScope.normalisiereServerName(server))) {
                        return true;
                    }
                }
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(GuiManager.class).trace("Scope-Validierung übersprungen.", e);
            }
            return false;
        }
        return false;
    }

    private void klickBestaetigen(Player spieler, GuiSitzung sitzung, int slot) {
        if (verweigertOhneGuiRecht(spieler)) {
            return;
        }
        if (slot == 22) {
            oeffneHaupt(spieler);
            return;
        }
        if (slot == 13) {
            if (!darfSilent(spieler)) {
                spieler.sendMessage(prefixHinweis("Silent erfordert punish.allow-silent-syntax.", NamedTextColor.RED));
                return;
            }
            sitzung.wechselSilent();
            oeffneBestaetigen(spieler);
            return;
        }
        if (slot == 15) {
            if (!sitzung.bereitZumSenden()) {
                spieler.sendMessage(prefixHinweis("Noch nicht komplett.", NamedTextColor.RED));
                return;
            }
            var pruefAktion = sitzung.aktion();
            if (pruefAktion != null
                    && !GuiDatenDienst.hatRecht(spieler, pruefAktion.permission())) {
                spieler.sendMessage(prefixHinweis(
                        "Dazu fehlt dir das Recht " + pruefAktion.permission() + ".", NamedTextColor.RED));
                return;
            }
            if (!darfSilent(spieler)) {
                sitzung.silent(false);
            }
            boolean vorschau = pruefAktion != null && pruefAktion.entstrafe();
            String ziel = vorschau ? Protokoll.GUI_VORSCHAU
                    : sitzung.punkte() == null ? "" : sitzung.punkte().toString();
            sendeAktion(spieler, sitzung.baueZeile(), ziel, () -> {
                sitzungSchliessen(spieler.getUniqueId());
                spieler.closeInventory();
            });
        }
    }

    private void merkeHerkunft(Player spieler, GuiMenues.Menue menue) {
        var stapel = rueckweg.computeIfAbsent(spieler.getUniqueId(), id -> new java.util.ArrayDeque<>());
        if (stapel.size() >= 16) { stapel.removeLast(); }
        stapel.push(new Herkunft(menue, sitzung(spieler).seite()));
    }

    private void zurueck(Player spieler) {
        var stapel = rueckweg.get(spieler.getUniqueId());
        var herkunft = stapel == null ? null : stapel.poll();
        if (herkunft == null) {
            oeffneHaupt(spieler);
            return;
        }
        int seite = herkunft.seite();
        switch (herkunft.menue()) {
            case STATUS -> oeffneStatus(spieler, seite);
            case HISTORY -> oeffneHistory(spieler, seite);
            case REPORTS -> oeffneReports(spieler, seite);
            case DOSSIER -> oeffneDossier(spieler, seite);
            case FAELLE, FALL, STRAFKATALOG, PRUEFUNG -> oeffneModeration(spieler, herkunft.menue(), seite);
            case BESTAETIGEN -> oeffneBestaetigen(spieler);
            default -> oeffneHaupt(spieler);
        }
    }

    private void klickAufheben(Player spieler, GuiMenues.GuiHolder holder, int slot) {
        if (slot == 22) {
            zurueck(spieler);
        } else if (slot == 15) {
            var zeile = holder.zeilen().get(slot);
            if (zeile != null && zeile.aktion().startsWith(GuiMenues.AUFHEBEN)) {
                sendeAktion(spieler, zeile.meta(), zeile.aktion().substring(GuiMenues.AUFHEBEN.length()),
                        () -> {
                            var stapel = rueckweg.get(spieler.getUniqueId());
                            if (stapel != null && !stapel.isEmpty()
                                    && stapel.peek().menue() == GuiMenues.Menue.BESTAETIGEN) {
                                sitzungSchliessen(spieler.getUniqueId());
                                spieler.closeInventory();
                            } else {
                                zurueck(spieler);
                            }
                        });
            }
        }
    }

    private void sendeAktion(Player spieler, String befehl, String ziel, Runnable nachErfolg) {
        UUID uuid = spieler.getUniqueId();
        var sitzung = sitzungen.get(uuid);
        var bindung = bindungen.get(uuid);
        Inventory vorher = spieler.getOpenInventory().getTopInventory();
        if (verweigertOhneGuiRecht(spieler) || sitzung == null || bindung == null
                || befehl.isBlank() || befehl.length() > Protokoll.MAX_GUI_BEFEHL) {
            spieler.sendMessage(prefixHinweis("Bitte Menü neu öffnen und Auswahl prüfen.", NamedTextColor.RED));
            return;
        }
        long id = kanal.naechsteGuiId();
        if (laufend.putIfAbsent(uuid, id) != null) { return; }
        var anfrage = new Protokoll.GuiAnfrage(id, uuid, Protokoll.GUI_AKTION, ziel, bindung, 1, befehl);
        try {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                Protokoll.GuiAntwort antwort;
                try {
                    antwort = kanal.frageGuiAn(anfrage, 10_000L);
                } catch (Exception e) {
                    org.slf4j.LoggerFactory.getLogger(GuiManager.class).warn("GUI-Aktion ohne Antwort.", e);
                    antwort = null;
                }
                var ergebnis = antwort;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!laufend.remove(uuid, id) || Bukkit.getPlayer(uuid) != spieler
                            || sitzungen.get(uuid) != sitzung || !bindung.equals(bindungen.get(uuid))) {
                        return;
                    }
                    if (ergebnis == null || ergebnis.requestId() != id || !ergebnis.erfolg()) {
                        String fehler = ergebnis != null && ergebnis.requestId() == id ? ergebnis.nachricht()
                                : "Ergebnis offen. Vor einem neuen Versuch den Stand prüfen.";
                        spieler.sendMessage(prefixHinweis(fehler, NamedTextColor.RED));
                        return;
                    }
                    if (!vorher.equals(spieler.getOpenInventory().getTopInventory())) { return; }
                    if (Protokoll.GUI_VORSCHAU.equals(ziel)) {
                        if (ergebnis.eintraege().size() == 1
                                && ergebnis.eintraege().getFirst().aktion().startsWith(GuiMenues.AUFHEBEN)) {
                            merkeHerkunft(spieler, GuiMenues.Menue.BESTAETIGEN);
                            spieler.openInventory(GuiMenues.aufheben(ergebnis.eintraege().getFirst()));
                        } else {
                            spieler.sendMessage(prefixHinweis("Vorschau nicht verfügbar.", NamedTextColor.RED));
                        }
                    } else {
                        nachErfolg.run();
                    }
                });
            });
        } catch (RuntimeException e) {
            laufend.remove(uuid, id);
            throw e;
        }
    }

    private static boolean istModerationsMenue(GuiMenues.Menue menue) {
        return switch (menue) {
            case FAELLE, FALL, STRAFKATALOG, PRUEFUNG -> true;
            default -> false;
        };
    }

    private void oeffneModeration(Player spieler, GuiMenues.Menue menue, int seite) {
        String typ = switch (menue) {
            case FAELLE -> Protokoll.GUI_FAELLE;
            case FALL -> Protokoll.GUI_FALL;
            case STRAFKATALOG -> Protokoll.GUI_STRAFKATALOG;
            case PRUEFUNG -> Protokoll.GUI_PRUEFUNG;
            default -> throw new IllegalArgumentException("Unbekannte Moderationsansicht.");
        };
        String kopf = switch (menue) {
            case FAELLE -> "Fälle";
            case FALL -> "Fall";
            case STRAFKATALOG -> "Strafkatalog";
            case PRUEFUNG -> "Prüfung";
            default -> typ;
        };
        ladeUndOeffne(spieler, menue, kopf, typ, seite,
                menue == GuiMenues.Menue.FALL ? String.valueOf(fallIds.getOrDefault(spieler.getUniqueId(), 0L)) : "");
    }

    private void klickListe(Player spieler, GuiSitzung sitzung, int slot, GuiMenues.GuiHolder holder) {
        var menue = holder.menue();
        if (verweigertOhneGuiRecht(spieler)) {
            return;
        }
        if (slot == 45) {
            zurueck(spieler);
            return;
        }
        if (slot == 49) {
            int seite = sitzung.seite();
            if (menue == GuiMenues.Menue.STATUS) {
                oeffneStatus(spieler, seite);
            } else if (menue == GuiMenues.Menue.HISTORY) {
                oeffneHistory(spieler, seite);
            } else if (menue == GuiMenues.Menue.DOSSIER) {
                oeffneDossier(spieler, seite);
            } else if (istModerationsMenue(menue)) {
                oeffneModeration(spieler, menue, seite);
            } else {
                oeffneReports(spieler, seite);
            }
            return;
        }
        if (slot == 48 || slot == 50) {
            int delta = slot == 50 ? 1 : -1;
            int aktuell = sitzung.seite();
            if (delta < 0 && aktuell <= 1) {
                return;
            }
            if (delta > 0) {
                Integer bekannt = listenSeiten.get(spieler.getUniqueId());
                if (bekannt != null && aktuell >= Math.max(1, bekannt)) {
                    return;
                }
            }
            int neu = Math.max(1, aktuell + delta);
            sitzung.seite(neu);
            if (menue == GuiMenues.Menue.STATUS) {
                oeffneStatus(spieler, neu);
            } else if (menue == GuiMenues.Menue.HISTORY) {
                oeffneHistory(spieler, neu);
            } else if (menue == GuiMenues.Menue.DOSSIER) {
                oeffneDossier(spieler, neu);
            } else if (istModerationsMenue(menue)) {
                oeffneModeration(spieler, menue, neu);
            } else {
                oeffneReports(spieler, neu);
            }
            return;
        }
        if (slot >= 0 && slot < 45) {
            String aktion = holder.aktionen().get(slot);
            if (aktion != null && aktion.startsWith(GuiMenues.AUFHEBEN)) {
                var zeile = holder.zeilen().get(slot);
                if (zeile != null) {
                    merkeHerkunft(spieler, menue);
                    spieler.openInventory(GuiMenues.aufheben(zeile));
                }
                return;
            }
            if ("gui:status".equals(aktion) || aktion != null && aktion.startsWith("punish-status ")) {
                merkeHerkunft(spieler, menue);
                oeffneStatus(spieler, 1);
                return;
            }
            if (aktion != null && aktion.startsWith("punish-history ")) {
                merkeHerkunft(spieler, menue);
                oeffneHistory(spieler, 1);
                return;
            }
            if (aktion != null && aktion.startsWith("gui:")
                    && (menue == GuiMenues.Menue.DOSSIER || istModerationsMenue(menue))) {
                merkeHerkunft(spieler, menue);
                dossierAktion(spieler, sitzung, aktion);
                return;
            }
            if (aktion != null && !aktion.isBlank()) {
                if (menue == GuiMenues.Menue.DOSSIER && aktion.equals("reports")) {
                    merkeHerkunft(spieler, menue);
                    oeffneReports(spieler, 1);
                    return;
                }
                if ((menue == GuiMenues.Menue.REPORTS || menue == GuiMenues.Menue.DOSSIER)
                        && aktion.startsWith("reports info ")) {
                    String idRoh = aktion.substring("reports info ".length()).trim();
                    try {
                        long id = Long.parseLong(idRoh);
                        merkeHerkunft(spieler, menue);
                        oeffneReportInfo(spieler, id);
                    } catch (Exception e) {
                        spieler.sendMessage(prefixHinweis("Ungültige Report-ID.", NamedTextColor.RED));
                    }
                    return;
                }
                if (aktion.startsWith("punish-fall ")) {
                    sendeAktion(spieler, aktion, "", () -> oeffneModeration(spieler, menue, sitzung.seite()));
                } else if (aktion.startsWith("punish-katalog ") || aktion.startsWith("chatfilter-pruefung info ")
                        || aktion.startsWith("punish-note list ")) {
                    try {
                        kanal.sendeBefehl(spieler.getUniqueId(), aktion);
                        spieler.closeInventory();
                    } catch (Exception e) {
                        spieler.sendMessage(prefixHinweis("Proxy nicht erreichbar.", NamedTextColor.RED));
                    }
                }
            }
        }
    }

    private void dossierAktion(Player spieler, GuiSitzung sitzung, String aktion) {
        String befehl = aktion.substring("gui:".length()).trim().toLowerCase(java.util.Locale.ROOT);
        switch (befehl) {
            case "faelle" -> { oeffneModeration(spieler, GuiMenues.Menue.FAELLE, 1); return; }
            case "katalog" -> { oeffneModeration(spieler, GuiMenues.Menue.STRAFKATALOG, 1); return; }
            case "pruefung" -> { oeffneModeration(spieler, GuiMenues.Menue.PRUEFUNG, 1); return; }
            default -> {
                if (befehl.startsWith("fall:")) {
                    try {
                        fallIds.put(spieler.getUniqueId(), Long.parseLong(befehl.substring(5)));
                        oeffneModeration(spieler, GuiMenues.Menue.FALL, 1);
                    } catch (NumberFormatException e) {
                        spieler.sendMessage(prefixHinweis("Ungültige Fallnummer.", NamedTextColor.RED));
                    }
                    return;
                }
            }
        }
        GuiSitzung.Aktion ziel = null;
        for (GuiSitzung.Aktion kandidat : GuiSitzung.Aktion.values()) {
            if (kandidat.befehl().equals(befehl)) {
                ziel = kandidat;
                break;
            }
        }
        if (ziel == null) {
            return;
        }
        if (!GuiDatenDienst.hatRecht(spieler, ziel.permission())) {
            spieler.sendMessage(prefixHinweis(
                    "Dazu fehlt dir das Recht " + ziel.permission() + ".", NamedTextColor.RED));
            return;
        }
        if (sitzung.ziel().isBlank()) {
            spieler.sendMessage(prefixHinweis("Erst einen Spieler wählen.", NamedTextColor.YELLOW));
            return;
        }
        sitzung.aktion(ziel);
        sitzung.grund("");
        sitzung.dauer("");
        sitzung.stufe("medium");
        sitzung.schritt(ziel.brauchtGrund() ? GuiSitzung.Schritt.GRUND
                : ziel.brauchtDauer() ? GuiSitzung.Schritt.DAUER
                : ziel.brauchtScope() ? GuiSitzung.Schritt.SCOPE : GuiSitzung.Schritt.BESTAETIGEN);
        if (ziel.brauchtGrund()) {
            oeffneGrund(spieler);
        } else if (ziel.brauchtDauer()) {
            oeffneDauer(spieler);
        } else if (ziel.brauchtScope()) {
            oeffneScope(spieler);
        } else {
            oeffneBestaetigen(spieler);
        }
    }

    private void klickReportDetail(Player spieler, int slot) {
        if (verweigertOhneGuiRecht(spieler)) {
            return;
        }
        Long id = reportIds.get(spieler.getUniqueId());
        if (slot == 22) {
            reportIds.remove(spieler.getUniqueId());
            zurueck(spieler);
            return;
        }
        if (slot == 26) {
            if (id != null) {
                oeffneReportInfo(spieler, id);
            }
            return;
        }
        String aktion = aktionFuerSlot(spieler, slot);
        if (aktion == null || aktion.isBlank()) {
            return;
        }
        sendeAktion(spieler, aktion, "", () -> {
            if (id != null) { oeffneReportInfo(spieler, id); }
        });
    }

    private String aktionFuerSlot(Player spieler, int slot) {
        var inv = spieler.getOpenInventory().getTopInventory();
        // Gründe und andere Anzeigetexte dürfen keine Befehle festlegen.
        return inv.getHolder() instanceof GuiMenues.GuiHolder holder ? holder.aktionen().get(slot) : null;
    }

    private final java.util.Set<UUID> closeUeberspringen = ConcurrentHashMap.newKeySet();

    private void warteAufChat(Player spieler, Eingabe eingabe) {
        wartendeEingabe.put(spieler.getUniqueId(), new Dialog(spieler, sitzung(spieler), eingabe,
                System.currentTimeMillis(), new java.util.concurrent.atomic.AtomicBoolean()));
        closeUeberspringen.add(spieler.getUniqueId());
        spieler.closeInventory();
        Component hinweis = switch (eingabe) {
            case SPIELER -> Component.text("Schreibe den Spielernamen in den Chat ( Abbrechen mit 'abbrechen' ).", NamedTextColor.YELLOW);
            case GRUND -> Component.text("Schreibe den Grund in den Chat ( Abbrechen mit 'abbrechen' ).", NamedTextColor.YELLOW);
            case DAUER -> Component.text("Schreibe die Dauer in den Chat, z. B. 1h30m oder 7d. Abbruch mit 'abbrechen'.", NamedTextColor.YELLOW);
        };
        spieler.sendMessage(prefixHinweis(hinweis));
    }

    // Räumt eine wartende Chat-Eingabe auf, wenn das Inventar ohne den internen
    // warteAufChat-Close geschlossen wird (sonst fängt sie 60 s lang Chat ab).
    public void inventarGeschlossen(Player spieler) {
        if (spieler == null) {
            return;
        }
        UUID uuid = spieler.getUniqueId();
        if (closeUeberspringen.remove(uuid)) {
            return;
        }
        wartendeEingabe.remove(uuid);
    }

    public boolean chatEingabe(Player spieler, String nachricht) {
        UUID uuid = spieler.getUniqueId();
        Dialog dialog = wartendeEingabe.get(uuid);
        if (dialog == null || dialog.spieler() != spieler) {
            return false;
        }
        if (dialog.beansprucht().compareAndSet(false, true)) {
            Bukkit.getScheduler().runTask(plugin, () -> uebernehmeEingabe(uuid, dialog, nachricht));
        }
        return true;
    }

    private void uebernehmeEingabe(UUID uuid, Dialog dialog, String nachricht) {
        Player spieler = dialog.spieler();
        if (!wartendeEingabe.remove(uuid, dialog) || Bukkit.getPlayer(uuid) != spieler
                || sitzungen.get(uuid) != dialog.sitzung() || verweigertOhneGuiRecht(spieler)) {
            return;
        }
        if (System.currentTimeMillis() - dialog.start() > EINGABE_TTL_MILLIS) {
            spieler.sendMessage(prefixHinweis("Eingabe abgelaufen (60 s).", NamedTextColor.RED));
            return;
        }
        String text = nachricht == null ? "" : nachricht.trim();
        GuiSitzung sitzung = dialog.sitzung();
        if (!text.equalsIgnoreCase("abbrechen") && !text.equalsIgnoreCase("cancel")) {
            switch (dialog.typ()) {
                case SPIELER -> {
                    if (!text.matches("[A-Za-z0-9_.]{1,16}")) {
                        spieler.sendMessage(prefixHinweis("Ungültiger Name.", NamedTextColor.RED));
                        oeffneSpieler(spieler, 1);
                        return;
                    }
                    sitzung.ziel(text);
                }
                case GRUND -> {
                    if (!GuiSitzung.gueltigerGrund(text)) {
                        spieler.sendMessage(prefixHinweis("Gib einen Grund mit höchstens 120 Zeichen ein.", NamedTextColor.RED));
                        oeffneGrund(spieler);
                        return;
                    }
                    sitzung.grund(text);
                }
                case DAUER -> {
                    if (!GuiSitzung.gueltigeDauer(sitzung.aktion(), text)) {
                        spieler.sendMessage(prefixHinweis("Ungültige Dauer. Beispiel 1h30m.", NamedTextColor.RED));
                        oeffneDauer(spieler);
                        return;
                    }
                    sitzung.dauer(text);
                }
            }
        }
        oeffneHaupt(spieler);
    }

    public void schliessen(Player spieler) {
        if (spieler == null) {
            return;
        }
        sitzungSchliessen(spieler.getUniqueId());
    }

    private List<String> onlineNamen() {
        List<String> namen = new ArrayList<>();
        try {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online != null) {
                    namen.add(online.getName());
                }
            }
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(GuiManager.class).trace("Online-Namen konnten nicht gelesen werden.", e);
        }
        namen.sort(String.CASE_INSENSITIVE_ORDER);
        return namen;
    }

    private static Component prefixHinweis(String text, NamedTextColor farbe) {
        return Component.text().append(Component.text("[PunishSystem] ", NamedTextColor.RED))
                .append(Component.text(text, farbe)).build();
    }

    private static Component prefixHinweis(Component inhalt) {
        return Component.text().append(Component.text("[PunishSystem] ", NamedTextColor.RED))
                .append(inhalt).build();
    }

    static String klartext(net.kyori.adventure.text.Component komponente) {        if (komponente == null) {
            return "";
        }
        try {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                    .plainText().serialize(komponente);
        } catch (Exception e) {
            try {
                return komponente.toString();
            } catch (Exception ignored) {
                return "";
            }
        }
    }
}

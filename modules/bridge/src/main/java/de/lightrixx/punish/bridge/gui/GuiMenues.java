package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.net.Protokoll;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class GuiMenues {

    public enum Menue {
        HAUPT, SPIELER, AKTION, GRUND, DAUER, SCOPE, BESTAETIGEN, STATUS, HISTORY, REPORTS,
        AUFHEBEN, REPORT_DETAIL, DOSSIER, FAELLE, FALL, STRAFKATALOG, PRUEFUNG
    }

    public static final class GuiHolder implements InventoryHolder {
        private record Inhalt(Menue menue, Map<Integer, String> aktionen, Map<Integer, Protokoll.GuiZeile> zeilen,
                              int seite, int seiten) {}

        private final Inhalt inhalt;
        private Inventory inventar;

        public GuiHolder(Menue menue, Map<Integer, String> aktionen, Map<Integer, Protokoll.GuiZeile> zeilen,
                         int seite, int seiten) {
            java.util.Objects.requireNonNull(menue, "Das Menü darf nicht null sein.");
            inhalt = new Inhalt(menue, Map.copyOf(aktionen), Map.copyOf(zeilen), seite, seiten);
        }

        public GuiHolder(Menue menue, Map<Integer, String> aktionen) {
            this(menue, aktionen, Map.of(), 1, 1);
        }

        public GuiHolder(Menue menue) {
            this(menue, Map.of());
        }

        public Menue menue() { return inhalt.menue(); }
        public Map<Integer, String> aktionen() { return inhalt.aktionen(); }
        public Map<Integer, Protokoll.GuiZeile> zeilen() { return inhalt.zeilen(); }
        public int seite() { return inhalt.seite(); }
        public int seiten() { return inhalt.seiten(); }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof GuiHolder anderer && inhalt.equals(anderer.inhalt);
        }

        @Override
        public int hashCode() {
            return inhalt.hashCode();
        }

        @Override
        public @NotNull Inventory getInventory() {
            if (inventar == null) {
                throw new IllegalStateException("Das Menü hat noch kein Inventar.");
            }
            return inventar;
        }
    }

    private static Inventory inventar(GuiHolder holder, int groesse, Component titel) {
        // Bukkit benötigt den Holder bereits beim Erzeugen des zugehörigen Inventars.
        holder.inventar = Bukkit.createInventory(holder, groesse, titel);
        return holder.inventar;
    }

    private static final MiniMessage MM = MiniMessage.miniMessage();

    static final int ZURUECK = 45;
    static final int AKTUALISIEREN = 49;
    static final String AUFHEBEN = "gui:aufheben:";
    private static volatile Component titelPrefix = Component.text("Punish");

    static final String HAUPT_TITEL = "Menü";
    static final String ALTS_HINWEIS = "<yellow>IP-Heuristik, kein Beweis";

    public static void setTitelPrefix(String prefix) {
        Component formatiert = name(prefix == null || prefix.isBlank() ? "Punish" : prefix.trim());
        titelPrefix = kuerze(formatiert, new int[]{24});
    }

    private static Component kuerze(Component teil, int[] rest) {
        Component ergebnis = teil.children(List.of());
        if (teil instanceof net.kyori.adventure.text.TextComponent text) {
            String inhalt = text.content();
            int anzahl = Math.min(rest[0], inhalt.codePointCount(0, inhalt.length()));
            rest[0] -= anzahl;
            ergebnis = text.content(inhalt.substring(0, inhalt.offsetByCodePoints(0, anzahl))).children(List.of());
        }
        for (Component kind : teil.children()) {
            if (rest[0] == 0) { break; }
            ergebnis = ergebnis.append(kuerze(kind, rest));
        }
        return ergebnis;
    }

    private GuiMenues() {
    }

    static Component titel(String text) {
        return Component.text("[", net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY)
                .append(titelPrefix.colorIfAbsent(net.kyori.adventure.text.format.NamedTextColor.RED))
                .append(Component.text("] "))
                .append(Component.text(text, net.kyori.adventure.text.format.NamedTextColor.WHITE));
    }

    static Component name(String mini) {
        try {
            return MM.deserialize(mini);
        } catch (Exception e) {
            return Component.text(mini);
        }
    }

    static ItemStack item(Material material, String anzeigename, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(name(anzeigename));
            if (lore != null && !lore.isEmpty()) {
                List<Component> zeilen = new ArrayList<>();
                for (String eintrag : lore) {
                    zeilen.add(name(eintrag));
                }
                meta.lore(zeilen);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    static void setzeKopf(SkullMeta meta, String name) {
        var online = Bukkit.getPlayerExact(name);
        var besitzer = online != null ? online : Bukkit.getOfflinePlayerIfCached(name);
        if (besitzer != null) {
            meta.setOwningPlayer(besitzer);
        }
    }
    static ItemStack kopf(String spielerName, String anzeigename, List<String> lore) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        try {
            SkullMeta meta = (SkullMeta) stack.getItemMeta();
            if (meta != null) {
                meta.displayName(name(anzeigename));
                if (lore != null && !lore.isEmpty()) {
                    List<Component> zeilen = new ArrayList<>();
                    for (String eintrag : lore) {
                        zeilen.add(name(eintrag));
                    }
                    meta.lore(zeilen);
                }
                try {
                    setzeKopf(meta, spielerName);
                } catch (Exception e) {
                    org.slf4j.LoggerFactory.getLogger(GuiMenues.class).debug("Spielerkopf konnte nicht gesetzt werden.", e);
                }
                stack.setItemMeta(meta);
            }
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(GuiMenues.class).debug("Spielerkopf konnte nicht gebaut werden.", e);
        }
        return stack;
    }

    public static Inventory haupt(GuiSitzung sitzung) {
        return haupt(sitzung, true);
    }

    public static Inventory haupt(GuiSitzung sitzung, boolean darfAlts) {
        Inventory inv = inventar(new GuiHolder(Menue.HAUPT), 27, titel(HAUPT_TITEL + "  •  " + sitzung.vorschau()));
        String ziel = sitzung.ziel().isBlank() ? "<gray>nicht gewählt" : "<white>" + escape(sitzung.ziel());
        String aktion = sitzung.aktion() == null ? "<gray>nicht gewählt" : "<white>" + sitzung.aktion().befehl();
        inv.setItem(10, item(Material.PLAYER_HEAD, "<yellow>1. Spieler: " + ziel,
                List.of("<gray>Klick: Auswahl", "<gray>Aktuell: " + ziel)));
        inv.setItem(11, item(Material.IRON_SWORD, "<yellow>2. Aktion: " + aktion,
                List.of("<gray>ban, mute, kick, timeout, freeze …", "<gray>Aktuell: " + aktion)));
        inv.setItem(12, item(Material.PAPER, "<yellow>3. Grund: <white>" + escape(sitzung.grund().isBlank() ? "-" : sitzung.grund()),
                List.of("<gray>Klick: Auswahl")));
        inv.setItem(13, item(Material.CLOCK, "<yellow>4. Dauer/Stufe: <white>" + escape(dauerText(sitzung)),
                List.of("<gray>Klick: Auswahl")));
        boolean scopeWirksam = sitzung.aktion() == null || sitzung.aktion().brauchtScope();
        inv.setItem(14, item(Material.COMPASS,
                "<yellow>5. Scope: <white>" + (scopeWirksam ? escape(sitzung.scope()) : "nicht verwendet"),
                scopeWirksam
                        ? List.of("<gray>--global oder Server")
                        : List.of("<gray>Diese Aktion gilt immer netzwerkweit")));
        inv.setItem(15, item(sitzung.bereitZumSenden() ? Material.GREEN_CONCRETE : Material.RED_CONCRETE,
                "<yellow>6. Bestätigen: <white>" + escape(sitzung.vorschau()),
                sitzung.bereitZumSenden()
                        ? List.of("<green>Klick: Vorschau öffnen")
                        : List.of("<red>Noch nicht komplett", "<gray>Spieler+Aktion+Grund+Dauer")));
        inv.setItem(20, item(Material.ENDER_EYE, "<aqua>Status ansehen",
                List.of("<gray>Live vom Proxy")));
        inv.setItem(21, darfAlts
                ? item(Material.SPYGLASS, "<aqua>Alts ansehen",
                        sitzung.ziel().isBlank()
                                ? List.of("<red>Erst Spieler wählen", ALTS_HINWEIS)
                                : List.of("<gray>IP-Abgleich + Ban-Status", ALTS_HINWEIS,
                                        "<gray>Klick: /alts " + escape(sitzung.ziel())))
                : item(Material.GRAY_STAINED_GLASS, "<gray>Alts ansehen",
                        List.of("<red>Keine Berechtigung: punish.alts")));
        inv.setItem(22, item(Material.BOOK, "<aqua>History ansehen",
                List.of("<gray>Live vom Proxy")));
        inv.setItem(24, item(Material.WRITABLE_BOOK, "<aqua>Reports",
                List.of("<gray>Offene Meldungen")));
        inv.setItem(26, item(Material.BARRIER, "<red>Schließen", List.of()));
        return inv;
    }

    private static String dauerText(GuiSitzung sitzung) {
        if (sitzung.aktion() == GuiSitzung.Aktion.VERSTOSS) {
            return stufenText(sitzung.stufe(), sitzung.punkte());
        }
        return sitzung.dauer().isBlank() ? "-" : sitzung.dauer();
    }

    static String stufenText(String stufe, Integer punkte) {
        return punkte == null ? stufe : stufe + " (" + punkte + (punkte == 1 ? " Punkt)" : " Punkte)");
    }

    public static Inventory spieler(List<String> namen, int seite, boolean mehr) {
        Inventory inv = inventar(new GuiHolder(Menue.SPIELER), 54, titel("Spieler  •  Seite " + seite));
        int slot = 0;
        for (String n : namen) {
            if (slot >= 45) {
                break;
            }
            inv.setItem(slot++, kopf(n, "<white>" + escape(n), List.of("<gray>Klick: wählen")));
        }
        inv.setItem(45, item(Material.ARROW,
                seite > 1 ? "<gray>Seite -" : "<gray>Zurück",
                seite > 1 ? List.of("<gray>Eine Seite zurück") : List.of()));
        inv.setItem(48, item(Material.OAK_SIGN, "<yellow>Name eintippen",
                List.of("<gray>Klick, dann Namen in Chat schreiben")));
        inv.setItem(49, item(Material.BARRIER, "<red>Hauptmenü", List.of()));
        if (mehr) {
            inv.setItem(53, item(Material.ARROW, "<gray>Weiter", List.of()));
        }
        return inv;
    }

    public static Inventory aktion(Player sender) {
        Inventory inv = inventar(new GuiHolder(Menue.AKTION), 27, titel("Aktion wählen"));
        GuiSitzung.Aktion[] alle = GuiSitzung.Aktion.values();
        Material[] icons = {Material.IRON_SWORD, Material.NETHERITE_SWORD, Material.PAPER,
                Material.STICK, Material.CLOCK, Material.ICE, Material.BOOK, Material.WRITABLE_BOOK,
                Material.MAP, Material.MILK_BUCKET, Material.GREEN_DYE, Material.LIME_DYE, Material.TORCH};
        for (int i = 0; i < alle.length && i < 13; i++) {
            var a = alle[i];
            boolean darf = GuiDatenDienst.hatRecht(sender, a.permission());
            inv.setItem(7 + i,
                    item(darf ? icons[i % icons.length] : Material.GRAY_STAINED_GLASS,
                            (darf ? "<white>" : "<gray>") + a.befehl(),
                            darf ? List.of("<gray>Klick: wählen") : List.of("<red>Keine Berechtigung: " + a.permission())));
        }
        inv.setItem(22, item(Material.ARROW, "<gray>Zurück", List.of()));
        return inv;
    }

    public static Inventory grund(List<String> gruende) {
        return grund(gruende, java.util.Map.of());
    }

    public static Inventory grund(List<String> gruende, java.util.Map<String, String> vorlagen) {
        return grund(gruende, vorlagen, 1, false);
    }

    private static GuiHolder seite(Menue menue, List<String> werte, int nummer, int[] slots) {
        int seiten = Math.max(1, (werte.size() + slots.length - 1) / slots.length);
        int aktuell = Math.clamp(nummer, 1, seiten);
        int start = (aktuell - 1) * slots.length;
        Map<Integer, String> auswahl = new java.util.LinkedHashMap<>();
        for (int i = 0; i < slots.length && start + i < werte.size(); i++) {
            auswahl.put(slots[i], werte.get(start + i));
        }
        return new GuiHolder(menue, auswahl, Map.of(), aktuell, seiten);
    }

    private static Inventory katalog(GuiHolder holder, String titel, boolean lokal) {
        int groesse = holder.menue() == Menue.GRUND ? 54 : 27;
        String suffix = lokal ? " · lokal" : "";
        if (holder.seiten() > 1) { suffix += " · " + holder.seite() + "/" + holder.seiten(); }
        var inv = inventar(holder, groesse, titel(titel + suffix));
        inv.setItem(groesse == 54 ? 45 : 22, item(Material.ARROW, "<gray>Zurück", List.of()));
        if (holder.seite() > 1) {
            inv.setItem(groesse - 3, item(Material.ARROW, "<gray>Vorige Seite", List.of()));
        }
        if (holder.seite() < holder.seiten()) {
            inv.setItem(groesse - 1, item(Material.ARROW, "<gray>Weiter", List.of()));
        }
        return inv;
    }

    static Inventory grund(List<String> gruende, Map<String, String> vorlagen, int nummer, boolean lokal) {
        var holder = seite(Menue.GRUND, gruende, nummer, java.util.stream.IntStream.range(0, 44).toArray());
        var inv = katalog(holder, "Grund wählen", lokal);
        holder.aktionen().forEach((slot, grund) -> {
            String zeit = vorlagen.get(grund.trim().toLowerCase(java.util.Locale.ROOT));
            List<String> lore = zeit == null || zeit.isBlank() ? List.of("<gray>Klick: wählen")
                    : List.of("<gray>Klick: wählen", "<yellow>Empf. Dauer: <white>" + escape(zeit));
            inv.setItem(slot, item(Material.PAPER, "<white>" + escape(grund), lore));
        });
        inv.setItem(49, item(Material.OAK_SIGN, "<yellow>Grund eintippen",
                List.of("<gray>Klick, dann Grund in den Chat schreiben")));
        return inv;
    }

    public static Inventory dauer(GuiSitzung sitzung, List<String> dauern) {
        return dauer(sitzung, dauern, Map.of(), 1, false);
    }

    static Inventory dauer(GuiSitzung sitzung, List<String> dauern, Map<String, Integer> punkte,
                           int nummer, boolean lokal) {
        if (sitzung.aktion() == GuiSitzung.Aktion.VERSTOSS) {
            var stufen = List.of("low", "medium", "high");
            var slots = new int[]{11, 13, 15};
            var icons = List.of(Material.GREEN_CONCRETE, Material.YELLOW_CONCRETE, Material.RED_CONCRETE);
            var holder = seite(Menue.DAUER, stufen, 1, slots);
            var inv = katalog(holder, "Stufe wählen", lokal);
            for (int i = 0; i < slots.length; i++) {
                String stufe = stufen.get(i);
                inv.setItem(slots[i], item(icons.get(i), "<white>" + stufenText(stufe, punkte.get(stufe)),
                        List.of("<gray>Klick: wählen")));
            }
            return inv;
        }
        var werte = dauern.stream().filter(d -> GuiSitzung.gueltigeDauer(sitzung.aktion(), d)).toList();
        var holder = seite(Menue.DAUER, werte, nummer, new int[]{10, 11, 12, 14, 15, 16});
        var inv = katalog(holder, "Dauer wählen", lokal);
        holder.aktionen().forEach((slot, dauer) -> inv.setItem(slot, item(Material.CLOCK,
                "<white>" + escape(dauer), List.of("<gray>Klick: wählen"))));
        inv.setItem(13, item(Material.OAK_SIGN, "<yellow>Dauer eintippen",
                List.of("<gray>z. B. 1h30m, 7d" + (sitzung.aktion() == GuiSitzung.Aktion.FREEZE ? ", perm" : ""),
                        "<gray>Klick, dann in den Chat schreiben")));
        return inv;
    }

    public static Inventory scope(List<String> server) {
        return scope(server, 1, false);
    }

    static Inventory scope(List<String> server, int nummer, boolean lokal) {
        var flags = server.stream().map(de.lightrixx.punish.model.ServerScope::normalisiereServerName)
                .filter(java.util.Objects::nonNull).distinct()
                .map(n -> de.lightrixx.punish.model.ServerScope.server(n).alsFlag()).toList();
        var holder = seite(Menue.SCOPE, flags, nummer, new int[]{12, 13, 14, 15});
        var inv = katalog(holder, "Scope wählen", lokal);
        inv.setItem(11, item(Material.ENDER_EYE, "<white>--global", List.of("<gray>Netzwerkweit")));
        holder.aktionen().forEach((slot, flag) -> inv.setItem(slot, item(Material.COMPASS,
                "<white>" + escape(flag), List.of("<gray>Nur dieser Server"))));
        return inv;
    }

    static Inventory aufheben(Protokoll.GuiZeile zeile) {
        var holder = new GuiHolder(Menue.AUFHEBEN, Map.of(), Map.of(15, zeile), 1, 1);
        var inv = inventar(holder, 27, titel("Aufhebung bestätigen"));
        List<String> lore = new ArrayList<>();
        lore.add("<white>/" + escape(zeile.meta()));
        for (String zeileText : zeile.details().split("\n")) { lore.add("<gray>" + escape(zeileText)); }
        inv.setItem(11, item(Material.PAPER, "<yellow>" + escape(zeile.titel()), lore));
        inv.setItem(15, item(Material.RED_CONCRETE, "<red>Genau diesen Eintrag aufheben", lore));
        inv.setItem(22, item(Material.ARROW, "<gray>Zurück", List.of()));
        return inv;
    }

    public static Inventory bestaetigen(GuiSitzung sitzung) {
        return bestaetigen(sitzung, true);
    }

    public static Inventory bestaetigen(GuiSitzung sitzung, boolean darfSilent) {
        Inventory inv = inventar(new GuiHolder(Menue.BESTAETIGEN), 27, titel("Bestätigen"));
        inv.setItem(11, item(Material.PAPER, "<white>" + escape(sitzung.vorschau()),
                List.of("<gray>Ziel: " + escape(sitzung.ziel()), "<gray>Aktion: " + (sitzung.aktion() == null ? "-" : sitzung.aktion().befehl()),
                        "<gray>Grund: " + escape(sitzung.grund()), "<gray>Dauer: " + escape(dauerText(sitzung)),
                        "<gray>Scope: " + (sitzung.aktion() != null && !sitzung.aktion().brauchtScope()
                                ? "nicht verwendet" : escape(sitzung.scope())))));
        if (darfSilent) {
            inv.setItem(13, item(sitzung.silent() ? Material.GREEN_CONCRETE : Material.GRAY_CONCRETE,
                    sitzung.silent() ? "<green>Silent: AN (-s)" : "<gray>Silent: AUS",
                    List.of("<gray>Klick: umschalten", "<gray>Kein Team-Broadcast")));
        }
        inv.setItem(15, item(sitzung.bereitZumSenden() ? Material.GREEN_CONCRETE : Material.RED_CONCRETE,
                sitzung.bereitZumSenden() ? "<green>Bestätigen & senden" : "<red>Nicht komplett",
                List.of("<gray>" + escape(sitzung.vorschau()))));
        inv.setItem(22, item(Material.ARROW, "<gray>Zurück", List.of()));
        return inv;
    }

    public static Inventory liste(Menue menue, String kopf, Protokoll.GuiAntwort antwort) {
        int seiten = antwort == null ? 1 : Math.max(1, antwort.seiten());
        int seite = antwort == null ? 1 : Math.max(1, antwort.seite());
        java.util.Map<Integer, String> aktionen = new java.util.LinkedHashMap<>();
        Map<Integer, Protokoll.GuiZeile> zeilen = new java.util.HashMap<>();
        if (antwort != null && antwort.erfolg()) {
            int slot = 0;
            for (Protokoll.GuiZeile zeile : antwort.eintraege()) {
                if (slot >= 45) { break; }
                if (zeile == null) { continue; }
                if (!zeile.aktion().isBlank()) {
                    aktionen.put(slot, zeile.aktion());
                    zeilen.put(slot, zeile);
                }
                slot++;
            }
        }
        Inventory inv = inventar(new GuiHolder(menue, aktionen, zeilen, seite, seiten), 54,
                titel(kopf + "  •  " + seite + "/" + seiten));
        if (antwort == null || !antwort.erfolg()) {
            String titelText = antwort == null
                    ? "<red>Proxy antwortet nicht"
                    : "<red>" + escape(antwort.nachricht());
            inv.setItem(22, item(Material.RED_CONCRETE,
                    titelText,
                    List.of("<gray>" + escape(antwort == null ? "Timeout (4s)." : antwort.nachricht()),
                            "<gray>Nutze Chat-Befehl als Fallback")));
            inv.setItem(ZURUECK, item(Material.ARROW, "<gray>Zurück", List.of()));
            inv.setItem(AKTUALISIEREN, item(Material.SUNFLOWER, "<yellow>Erneut versuchen", List.of()));
            return inv;
        }
        int slot = 0;
        for (Protokoll.GuiZeile zeile : antwort.eintraege()) {
            if (slot >= 45) {
                break;
            }
            if (zeile == null) {
                continue;
            }
            Material icon = switch (zeile.typ()) {
                case "BAN", "PERMABANN" -> Material.IRON_SWORD;
                case "MUTE" -> Material.PAPER;
                case "TIMEOUT" -> Material.CLOCK;
                case "FREEZE" -> Material.ICE;
                case "KICK" -> Material.STICK;
                case "VERSTOSS" -> Material.REDSTONE;
                case "WARN" -> Material.BOOK;
                case "REPORT" -> Material.WRITABLE_BOOK;
                case "DOSSIER_STATUS" -> Material.NETHER_STAR;
                case "DOSSIER_AKTION" -> Material.LIME_DYE;
                default -> Material.MAP;
            };
            List<String> lore = new ArrayList<>();
            if (!zeile.details().isBlank()) {
                for (String teil : zeile.details().split("\n")) {
                    lore.add("<gray>" + escape(teil));
                }
            }
            if (!zeile.aktion().isBlank()) {
                if (zeile.aktion().startsWith(AUFHEBEN)) {
                    lore.add("<yellow>Klick: Aufhebung prüfen");
                } else if (zeile.aktion().equals("gui:status")) {
                    lore.add("<yellow>Klick: Aktive Strafen ansehen");
                } else if (zeile.aktion().startsWith("gui:")) {
                    lore.add("<yellow>Klick: Auswahl öffnen");
                } else {
                    lore.add("<yellow>Klick: /" + escape(zeile.aktion()));
                }
            }
            inv.setItem(slot++, item(icon, "<white>" + escape(zeile.titel()), lore));
        }
        if (slot == 0) {
            inv.setItem(22, item(Material.GREEN_CONCRETE, "<green>Keine Einträge", List.of()));
        }
        inv.setItem(ZURUECK, item(Material.ARROW, "<gray>Zurück", List.of()));
        if (seite > 1) { inv.setItem(48, item(Material.ARROW, "<gray>Seite -", List.of())); }
        inv.setItem(AKTUALISIEREN, item(Material.SUNFLOWER, "<yellow>Aktualisieren", List.of("<gray>Klick: neu laden")));
        if (seite < seiten) { inv.setItem(50, item(Material.ARROW, "<gray>Seite +", List.of())); }
        return inv;
    }

    public static Inventory reportDetail(Protokoll.GuiAntwort antwort, long id) {
        Protokoll.GuiZeile kopf = null;
        List<Protokoll.GuiZeile> aktionen = new ArrayList<>();
        if (antwort != null && antwort.erfolg()) {
            for (Protokoll.GuiZeile zeile : antwort.eintraege()) {
                if (zeile == null) {
                    continue;
                }
                if ("REPORT_AKTION".equals(zeile.typ())) {
                    aktionen.add(zeile);
                } else if (kopf == null) {
                    kopf = zeile;
                }
            }
        }
        int[] slots = {11, 13, 15};
        java.util.Map<Integer, String> slotAktionen = new java.util.LinkedHashMap<>();
        for (int i = 0; i < aktionen.size() && i < slots.length; i++) {
            String aktion = aktionen.get(i).aktion();
            if (!aktion.isBlank()) { slotAktionen.put(slots[i], aktion); }
        }
        Inventory inv = inventar(new GuiHolder(Menue.REPORT_DETAIL, slotAktionen), 27,
                titel("Report #" + id));
        if (antwort == null || !antwort.erfolg()) {
            inv.setItem(13, item(Material.RED_CONCRETE, "<red>Report nicht verfügbar",
                    List.of("<gray>" + escape(antwort == null ? "Timeout (4s)." : antwort.nachricht()))));
            inv.setItem(22, item(Material.ARROW, "<gray>Zurück zur Liste", List.of()));
            return inv;
        }
        if (kopf != null) {
            List<String> lore = new ArrayList<>();
            if (!kopf.details().isBlank()) {
                for (String teil : kopf.details().split("\n")) {
                    lore.add("<gray>" + escape(teil));
                }
            }
            inv.setItem(4, item(Material.WRITABLE_BOOK, "<white>" + escape(kopf.titel()), lore));
        }
        Material[] icons = {Material.LIME_CONCRETE, Material.RED_CONCRETE, Material.GRAY_CONCRETE};
        for (int i = 0; i < aktionen.size() && i < slots.length; i++) {
            Protokoll.GuiZeile zeile = aktionen.get(i);
            List<String> lore = new ArrayList<>();
            if (!zeile.details().isBlank()) {
                lore.add("<gray>" + escape(zeile.details()));
            }
            if (!zeile.aktion().isBlank()) {
                lore.add("<yellow>Klick: /" + escape(zeile.aktion()));
            }
            inv.setItem(slots[i], item(icons[i], "<white>" + escape(zeile.titel()), lore));
        }
        if (aktionen.isEmpty()) {
            inv.setItem(13, item(Material.GRAY_CONCRETE, "<gray>Keine Aktionen", List.of()));
        }
        inv.setItem(22, item(Material.ARROW, "<gray>Zurück zur Liste", List.of()));
        inv.setItem(26, item(Material.SUNFLOWER, "<yellow>Aktualisieren",
                List.of("<gray>Klick: neu laden")));
        return inv;
    }

    static String escape(String text) {
        return escapeTags(text);
    }

    static String escapeTags(String text) {
        if (text == null) {
            return "";
        }
        String entwaffnet;
        try {
            entwaffnet = MM.escapeTags(text);
        } catch (Exception e) {
            entwaffnet = text.replace("<", "").replace(">", "");
        }
        return entwaffnet.replace("\n", " ").replace("\r", " ");
    }
}

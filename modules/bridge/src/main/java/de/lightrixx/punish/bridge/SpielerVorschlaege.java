package de.lightrixx.punish.bridge;

import de.lightrixx.punish.model.IpBanRecord;
import de.lightrixx.punish.storage.PlayerCache;
import de.lightrixx.punish.util.TabHinweis;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

public final class SpielerVorschlaege {

    SpielerVorschlaege() {
    }

    private static final Logger LOG = LoggerFactory.getLogger(SpielerVorschlaege.class);
    private static final int MAX_VORSCHLAEGE = 25;

    private volatile BanCache banCache;
    private volatile MuteCache muteCache;
    private volatile TimeoutCache timeoutCache;
    private volatile IpMuteCache ipMuteCache;
    private volatile FreezeCache freezeCache;
    private volatile PlayerCache spielerCache;

    void mitStrafCaches(BanCache banCache, MuteCache muteCache,
                        TimeoutCache timeoutCache, IpMuteCache ipMuteCache) {
        this.banCache = banCache;
        this.muteCache = muteCache;
        this.timeoutCache = timeoutCache;
        this.ipMuteCache = ipMuteCache;
    }

    void mitFreezeCache(FreezeCache freezeCache) {
        this.freezeCache = freezeCache;
    }

    void mitSpielerCache(PlayerCache spielerCache) {
        this.spielerCache = spielerCache;
    }

    List<String> aktiveNamen(String befehl, String praefix) {
        long jetzt = System.currentTimeMillis();
        try {
            if ("pardon".equals(befehl) && banCache != null) {
                return aktiveTreffer(banCache.alle(), eintrag -> eintrag.istAktiv(jetzt) ? eintrag.name() : null, praefix);
            }
            if ("unmute".equals(befehl) && muteCache != null) {
                return aktiveTreffer(muteCache.alle(), eintrag -> eintrag.istAktiv(jetzt) ? eintrag.name() : null, praefix);
            }
            if ("untimeout".equals(befehl) && timeoutCache != null) {
                return aktiveTreffer(timeoutCache.alle(), eintrag -> eintrag.istAktiv(jetzt) ? eintrag.name() : null, praefix);
            }
            if ("unfreeze".equals(befehl) && freezeCache != null) {
                return aktiveTreffer(freezeCache.alle(), eintrag -> eintrag.istAktiv(jetzt) ? eintrag.name() : null, praefix);
            }
        } catch (RuntimeException e) {
            LOG.debug("Aktive Strafnamen für /{} konnten nicht gelesen werden.", befehl, e);
            return List.of();
        }
        return spielerVorschlagFallback(praefix);
    }

    private <T> List<String> aktiveTreffer(List<T> eintraege, Function<T, String> aktiverName,
                                          String praefix) {
        String gesucht = praefix == null ? "" : praefix.trim().toLowerCase(Locale.ROOT);
        Set<String> namen = new LinkedHashSet<>();
        boolean aktiveVorhanden = false;
        for (T eintrag : eintraege) {
            if (eintrag == null) continue;
            String name = aktiverName.apply(eintrag);
            if (name == null || name.isBlank()) continue;
            aktiveVorhanden = true;
            if (name.trim().toLowerCase(Locale.ROOT).startsWith(gesucht)) {
                namen.add(name.trim());
                if (namen.size() >= 50) break;
            }
        }
        if (!aktiveVorhanden) return spielerVorschlagFallback(praefix);
        List<String> gefiltert = new ArrayList<>(TabHinweis.filtere(new ArrayList<>(namen), praefix));
        gefiltert.sort(String.CASE_INSENSITIVE_ORDER);
        return TabHinweis.begrenzeDistinct(gefiltert, MAX_VORSCHLAEGE);
    }

    List<String> aktiveIps(String befehl, String prefix) {
        long jetzt = System.currentTimeMillis();
        String gesucht = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        Set<String> ips = new LinkedHashSet<>();
        try {
            if ("unmute-ip".equals(befehl) && ipMuteCache != null) {
                for (var eintrag : ipMuteCache.alle()) {
                    if (eintrag != null && eintrag.istAktiv(jetzt) && eintrag.ip() != null
                            && ! eintrag.ip().isBlank()) {
                        String ip = eintrag.ip().trim();
                        if (gesucht.isEmpty() || ip.toLowerCase(Locale.ROOT).startsWith(gesucht)) {
                            ips.add(ip);
                        }
                    }
                    if (ips.size() >= MAX_VORSCHLAEGE) {
                        break;
                    }
                }
            }
        } catch (RuntimeException e) {
            LOG.trace("Aktive IP-Strafen konnten nicht gelesen werden.", e);
        }
        List<String> gefiltert = TabHinweis.filtere(new ArrayList<>(ips), prefix);
        if (! gefiltert.isEmpty()) {
            gefiltert.sort(String.CASE_INSENSITIVE_ORDER);
            return TabHinweis.begrenzeDistinct(gefiltert, MAX_VORSCHLAEGE);
        }
        return List.of();
    }

    private List<String> spielerVorschlagFallback(String prefix) {
        try {
            Set<String> vorschlaege = new LinkedHashSet<>(filtereBestrafbareOnline(null, "", new LinkedHashSet<>()));
            List<String> gefiltert = new ArrayList<>(TabHinweis.filtere(new ArrayList<>(vorschlaege), prefix));
            gefiltert.sort(String.CASE_INSENSITIVE_ORDER);
            return TabHinweis.begrenzeDistinct(gefiltert, MAX_VORSCHLAEGE);
        } catch (RuntimeException e) {
            LOG.debug("Ersatzvorschläge für Spielernamen nicht verfügbar.", e);
            return List.of();
        }
    }

    private static final List<String> IGNORE_KNOTEN = List.of(
            "punish.ignore.*",
            "punish.ignore.ban",
            "punish.ignore.mute",
            "punish.ignore.timeout",
            "punish.ignore.freeze",
            "punish.ignore.kick",
            "punish.ignore.warn",
            "punish.ignore.verstoss",
            "punish.ignore.note",
            "punish.ignore.alts",
            "punish.ignore.report");

    static boolean istGeschuetzt(Player ziel) {
        if (ziel == null) return true;
        try {
            for (String knoten : IGNORE_KNOTEN) {
                if (ziel.hasPermission(knoten)) return true;
            }
            return false;
        } catch (RuntimeException e) {
            LOG.debug("Spielerschutz nicht prüfbar. Ziel wird bei TAB ausgeblendet.", e);
            return true;
        }
    }

    List<String> namen(CommandSender sender, String prefix) {
        String vergleich = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        Set<String> online = new LinkedHashSet<>();
        Set<String> kombiniert = new LinkedHashSet<>(filtereBestrafbareOnline(sender, vergleich, online));
        if (vergleich.length() >= 3 && kombiniert.size() < MAX_VORSCHLAEGE) {
            for (String offline : offlineVorschlaege(sender, vergleich, online)) {
                if (kombiniert.size() >= MAX_VORSCHLAEGE) {
                    break;
                }
                kombiniert.add(offline);
            }
        }
        List<String> ergebnis = new ArrayList<>(TabHinweis.filtere(new ArrayList<>(kombiniert), prefix));
        ergebnis.sort(String.CASE_INSENSITIVE_ORDER);
        return TabHinweis.begrenzeDistinct(ergebnis, MAX_VORSCHLAEGE);
    }

    public static List<String> onlineNamen(CommandSender sender, String prefix) {
        return filtereBestrafbareOnline(sender, prefix, null);
    }

    private static List<String> filtereBestrafbareOnline(CommandSender sender, String vergleichRaw,
                                                        Set<String> onlineNamen) {
        String vergleich = vergleichRaw == null ? "" : vergleichRaw.trim().toLowerCase(Locale.ROOT);
        String eigenerName = sender instanceof Player spieler ? spieler.getName() : null;
        List<String> namen = new ArrayList<>();
        try {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online == null) {
                    continue;
                }
                String name = online.getName();
                if (onlineNamen != null) {
                    onlineNamen.add(name.toLowerCase(Locale.ROOT));
                }
                if (name.equalsIgnoreCase(eigenerName)) {
                    continue;
                }
                if (istGeschuetzt(online)) {
                    continue;
                }
                if (vergleich.isEmpty() || name.toLowerCase(Locale.ROOT).startsWith(vergleich)) {
                    namen.add(name);
                }
                if (namen.size() >= MAX_VORSCHLAEGE) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            LOG.trace("Online-Spieler konnten nicht gelesen werden.", e);
        }
        namen.sort(String.CASE_INSENSITIVE_ORDER);
        return namen;
    }

    // Ein gemeinsamer Abruf pro Bridge. Bei jedem TAB nur Namen vergleichen, keine Profile lesen.
    private static List<String> offlineNamen = List.of();
    private static long offlineStand;

    private static synchronized List<String> offlineSpielerMitCache() {
        long jetzt = System.nanoTime();
        if (offlineStand != 0 && jetzt - offlineStand < 30_000_000_000L) {
            return offlineNamen;
        }
        try {
            var frisch = new ArrayList<String>();
            for (var offline : Bukkit.getOfflinePlayers()) {
                String name = offline.getName();
                if (name != null && !name.isBlank()) frisch.add(name.trim());
            }
            offlineNamen = List.copyOf(frisch);
            offlineStand = jetzt;
        } catch (RuntimeException e) {
            LOG.debug("Offline-Spieler konnten nicht gelesen werden.", e);
        }
        return offlineNamen;
    }

    private List<String> offlineVorschlaege(CommandSender sender, String vergleich, Set<String> online) {
        Set<String> klein = new LinkedHashSet<>(online);
        if (sender instanceof Player spieler) {
            klein.add(spieler.getName().toLowerCase(Locale.ROOT));
        }
        List<String> treffer = new ArrayList<>();
        for (String name : offlineSpielerMitCache()) {
            if (name.regionMatches(true, 0, vergleich, 0, vergleich.length())
                    && klein.add(name.toLowerCase(Locale.ROOT))) {
                treffer.add(name);
                if (treffer.size() >= MAX_VORSCHLAEGE) {
                    break;
                }
            }
        }
        PlayerCache cache = spielerCache;
        if (treffer.size() < MAX_VORSCHLAEGE && cache != null) {
            try {
                treffer.addAll(cache.namensvorschlaege(vergleich, klein, MAX_VORSCHLAEGE - treffer.size()));
            } catch (RuntimeException e) {
                LOG.trace("Spieler-Cache konnte nicht gelesen werden.", e);
            }
        }
        treffer.sort(String.CASE_INSENSITIVE_ORDER);
        return treffer;
    }

    List<String> onlineIps(CommandSender sender) {
        if (!BridgeBefehlWeiterleitung.hat(sender, "punish.alts")
                && !BridgeBefehlWeiterleitung.hat(sender, "punish.deleteip")) {
            return List.of();
        }
        Set<String> ips = new LinkedHashSet<>();
        try {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online == null) {
                    continue;
                }
                String roh = null;
                try {
                    var adresse = online.getAddress();
                    if (adresse != null && adresse.getAddress() != null) {
                        roh = adresse.getAddress().getHostAddress();
                    }
                } catch (RuntimeException e) {
                    LOG.trace("Online-IP konnte nicht gelesen werden.", e);
                }
                if (roh == null || roh.isBlank() || roh.equalsIgnoreCase("unbekannt")) {
                    continue;
                }
                try {
                    String kanonisch = IpBanRecord.kanonisieren(roh.trim());
                    ips.add(kanonisch);
                } catch (RuntimeException e) {
                    LOG.trace("Online-IP konnte nicht kanonisiert werden.", e);
                }
            }
        } catch (RuntimeException e) {
            LOG.trace("Online-IPs konnten nicht gelesen werden.", e);
        }
        return new ArrayList<>(ips);
    }
}

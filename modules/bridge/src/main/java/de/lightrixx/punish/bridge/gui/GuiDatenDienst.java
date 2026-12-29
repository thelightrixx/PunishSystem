package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.BridgeKonfiguration;
import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.net.Protokoll;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holt GUI-Daten live vom Proxy (mit Timeout + lokalem Fallback).
 * Katalog wird 5 Minuten gecacht, damit der Builder flüssig bleibt.
 */
public final class GuiDatenDienst {

    private static final long TIMEOUT_MILLIS = 4000L;
    private static final long KATALOG_TTL_MILLIS = 5L * 60L * 1000L;
    private static final ConcurrentHashMap<UUID, java.util.Set<String>> proxyRechte = new ConcurrentHashMap<>();

    private final KanalClient kanal;
    private final BridgeKonfiguration config;

    private volatile long generation;
    private final Map<String, KatalogCacheEintrag> befehlKataloge = new ConcurrentHashMap<>();

    private record KatalogCacheEintrag(Katalog katalog, long zeit) {
    }

    public record Katalog(List<String> gruende, List<String> dauern,
                          List<String> server, List<String> stufen,
                          Map<String, String> vorlagen, Map<String, Integer> punkte) {
        public Katalog {
            gruende = List.copyOf(gruende);
            dauern = List.copyOf(dauern);
            server = List.copyOf(server);
            stufen = List.copyOf(stufen);
            vorlagen = Map.copyOf(vorlagen);
            punkte = Map.copyOf(punkte);
        }

        public Katalog(List<String> gruende, List<String> dauern, List<String> server, List<String> stufen,
                       Map<String, String> vorlagen) {
            this(gruende, dauern, server, stufen, vorlagen, Map.of());
        }

        public Katalog(List<String> gruende, List<String> dauern, List<String> server, List<String> stufen) {
            this(gruende, dauern, server, stufen, Map.of());
        }
    }

    public GuiDatenDienst(KanalClient kanal, BridgeKonfiguration config) {
        this.kanal = Objects.requireNonNull(kanal, "Der Kanal darf nicht null sein.");
        this.config = Objects.requireNonNull(config, "Die Konfiguration darf nicht null sein.");
    }

    public Protokoll.GuiAntwort frageAn(Player spieler, String typ, String ziel,
                                        String filter, int seite, String extra) {
        UUID alsUuid = spieler == null ? null : spieler.getUniqueId();
        long id = kanal.naechsteGuiId();
        var anfrage = new Protokoll.GuiAnfrage(id, alsUuid, typ, ziel, filter, seite, extra);
        return kanal.frageGuiAn(anfrage, TIMEOUT_MILLIS);
    }

    java.util.Set<String> ladeRechte(UUID uuid) {
        return ladeRechte(uuid, Protokoll.GUI_VERSION + ":" + UUID.randomUUID());
    }

    java.util.Set<String> ladeRechte(UUID uuid, String bindung) {
        var anfrage = new Protokoll.GuiAnfrage(kanal.naechsteGuiId(), uuid,
                Protokoll.GUI_RECHTE, "", bindung, 1, "");
        var antwort = kanal.frageGuiAn(anfrage, TIMEOUT_MILLIS);
        if (antwort == null || antwort.requestId() != anfrage.requestId()) {
            throw new IllegalStateException("GUI-Rechte konnten nicht vom Proxy bestätigt werden.");
        }
        if (!antwort.erfolg()) {
            return java.util.Set.of();
        }
        if (!bindung.equals(antwort.nachricht())) {
            throw new IllegalStateException("Die Proxy-Version bestätigt keine GUI-Sitzung.");
        }
        return antwort.eintraege().stream().filter(z -> "RECHT".equals(z.typ()))
                .map(Protokoll.GuiZeile::titel).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    static void setzeRechte(UUID uuid, java.util.Set<String> rechte) {
        proxyRechte.put(uuid, java.util.Set.copyOf(rechte));
    }

    static boolean hatRecht(Player spieler, String knoten) {
        return spieler != null && proxyRechte.getOrDefault(spieler.getUniqueId(), java.util.Set.of()).contains(knoten);
    }

    static void verwerfeRechte(UUID uuid) {
        proxyRechte.remove(uuid);
    }

    public Katalog katalog(Player spieler) {
        return katalog(spieler, "");
    }

    public Katalog katalogWennFrisch() {
        return katalogWennFrisch("");
    }

    public Katalog katalogLokal() {
        return katalogLokal("");
    }

    private static String normiere(String befehl) {
        return befehl == null ? "" : befehl.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public Katalog katalog(Player spieler, String befehl) {
        return ladeKatalog(spieler.getUniqueId(), befehl);
    }

    Katalog ladeKatalog(UUID uuid, String befehl) {
        long stand = generation;
        String key = normiere(befehl);
        Katalog vorhanden = katalogWennFrisch(key);
        if (vorhanden != null) {
            return vorhanden;
        }
        Katalog neu = null;
        try {
            neu = vomProxy(uuid, key, stand);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(GuiDatenDienst.class)
                    .warn("GUI-Katalog für '{}' nicht vollständig geladen.", key, e);
        }
        synchronized (this) {
            if (neu != null && generation == stand) {
                befehlKataloge.put(key, new KatalogCacheEintrag(neu, System.currentTimeMillis()));
                return neu;
            }
        }
        return katalogLokal(key);
    }

    public Katalog katalogWennFrisch(String befehl) {
        var eintrag = befehlKataloge.get(normiere(befehl));
        return eintrag != null && System.currentTimeMillis() - eintrag.zeit() < KATALOG_TTL_MILLIS
                ? eintrag.katalog() : null;
    }

    public Katalog katalogLokal(String befehl) {
        return baueLokalenKatalog(normiere(befehl));
    }

    private Katalog vomProxy(UUID uuid, String befehl, long stand) {
        List<String> gruende = new ArrayList<>();
        List<String> dauern = new ArrayList<>();
        List<String> server = new ArrayList<>();
        Map<String, String> vorlagen = new java.util.LinkedHashMap<>();
        Map<String, Integer> punkte = new java.util.HashMap<>();
        int gesamt = 0;
        int gelesen = 0;
        int seiten = 1;
        String version = "";
        for (int seite = 1; seite <= seiten; seite++) {
            if (stand != generation) { return null; }
            var anfrage = new Protokoll.GuiAnfrage(kanal.naechsteGuiId(), uuid,
                    Protokoll.GUI_KATALOG, "", Protokoll.GUI_VERSION, seite, befehl);
            var antwort = kanal.frageGuiAn(anfrage, TIMEOUT_MILLIS);
            if (antwort == null || !antwort.erfolg() || antwort.requestId() != anfrage.requestId()
                    || antwort.seite() != seite || antwort.seiten() > 20) {
                return null;
            }
            if (seite == 1) {
                seiten = antwort.seiten();
                gesamt = antwort.gesamt();
                version = antwort.nachricht();
            }
            if (antwort.seiten() != seiten || antwort.gesamt() != gesamt || !version.equals(antwort.nachricht())
                    || (seiten > 1 && antwort.eintraege().isEmpty())) {
                return null;
            }
            for (var zeile : antwort.eintraege()) {
                gelesen++;
                String key = zeile.titel().trim();
                if (key.isEmpty()) { return null; }
                switch (zeile.typ()) {
                    case "GRUND" -> gruende.add(key);
                    case "DAUER" -> dauern.add(key);
                    case "SERVER" -> server.add(key);
                    case "VORLAGE" -> vorlagen.putIfAbsent(key.toLowerCase(java.util.Locale.ROOT), zeile.details().trim());
                    case "STUFE" -> punkte.put(key, Integer.parseInt(zeile.details()));
                    default -> { /* Neue Kategorien beeinflussen die Seitenzählung. */ }
                }
            }
        }
        return gelesen == gesamt ? new Katalog(gruende, dauern, server,
                List.of("low", "medium", "high"), vorlagen, punkte) : null;
    }

    private Katalog baueLokalenKatalog(String befehl) {
        boolean gefiltert = befehl != null && !befehl.isBlank();
        List<String> gruende = new ArrayList<>(
                gefiltert ? config.grundListe(befehl) : config.tabGrundListe());
        List<String> dauern = new ArrayList<>(
                gefiltert ? config.dauerListe(befehl) : config.tabDauerListe());
        List<String> server = new ArrayList<>(config.bekannteServer());
        java.util.Map<String, String> vorlagen = new java.util.LinkedHashMap<>(
                gefiltert ? config.vorlagenFuer(befehl) : java.util.Map.of());
        if (gruende.isEmpty()) {
            gruende = config.guiFallbackGruende();
        }
        if (dauern.isEmpty()) {
            dauern = config.guiFallbackDauern();
        }
        return new Katalog(List.copyOf(gruende), List.copyOf(dauern),
                List.copyOf(server), List.of("low", "medium", "high"), java.util.Map.copyOf(vorlagen));
    }

    public synchronized void invalideKatalog() {
        generation++;
        befehlKataloge.clear();
    }
}

package de.lightrixx.punish.bridge.papi;

import de.lightrixx.punish.bridge.KanalClient;
import de.lightrixx.punish.net.Protokoll;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Cached Proxy-Strafwerte für PlaceholderAPI (TTL 30s, async Refresh).
 * PAPI ruft synchron und oft auf – niemals auf dem Main-Thread blockieren:
 * frische/stale Werte sofort liefern, Refresh nebenbei anstoßen.
 */
public final class PlatzhalterCache {

    private static final Logger LOG = LoggerFactory.getLogger(PlatzhalterCache.class);
    private static final long TTL_MILLIS = 30L * 1000L;
    private static final long MAX_ALTER_MILLIS = 120L * 1000L;
    private static final long ABFRAGE_PAUSE_MILLIS = 5000L;
    private static final long TIMEOUT_MILLIS = 2500L;
    private static final int MAX_EINTRAEGE = 1000;

    record Stand(Protokoll.PlatzhalterAntwort antwort, long alterMillis) {
        String aktualitaet() {
            if (antwort == null) {
                return "unavailable";
            }
            return alterMillis < TTL_MILLIS ? "fresh" : "stale";
        }
    }

    private record Schluessel(UUID betrachter, String ziel) {
    }

    private record Eintrag(Protokoll.PlatzhalterAntwort antwort, long antwortZeit, long abfrageZeit) {
    }

    private final Plugin plugin;
    private final KanalClient kanal;
    private final LongSupplier uhr;
    private final ConcurrentHashMap<Schluessel, Eintrag> cache = new ConcurrentHashMap<>();

    public PlatzhalterCache(Plugin plugin, KanalClient kanal) {
        this(plugin, kanal, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    PlatzhalterCache(Plugin plugin, KanalClient kanal, LongSupplier uhr) {
        this.plugin = Objects.requireNonNull(plugin, "Das Plugin darf nicht null sein.");
        this.kanal = Objects.requireNonNull(kanal, "Der Kanal darf nicht null sein.");
        this.uhr = Objects.requireNonNull(uhr, "Die Uhr darf nicht null sein.");
    }

    public Protokoll.PlatzhalterAntwort aktuelle(Player betrachter, String zielName) {
        return stand(betrachter, zielName).antwort();
    }

    Stand stand(Player betrachter, String zielName) {
        Schluessel schluessel = schluesselFuer(betrachter, zielName);
        if (schluessel == null) {
            return new Stand(null, -1L);
        }
        Eintrag eintrag = cache.get(schluessel);
        long jetzt = uhr.getAsLong();
        long alter = eintrag == null ? Long.MAX_VALUE : Math.max(0L, jetzt - eintrag.antwortZeit());
        if (eintrag == null || eintrag.antwort() == null || alter >= TTL_MILLIS) {
            aktualisierenAsync(betrachter, zielName, schluessel);
        }
        return alter < MAX_ALTER_MILLIS && eintrag.antwort() != null
                ? new Stand(eintrag.antwort(), alter) : new Stand(null, -1L);
    }

    private void begrenze(long jetzt) {
        if (cache.size() <= MAX_EINTRAEGE) {
            return;
        }
        cache.entrySet().removeIf(e -> jetzt - e.getValue().abfrageZeit() >= MAX_ALTER_MILLIS
                && (e.getValue().antwort() == null || jetzt - e.getValue().antwortZeit() >= MAX_ALTER_MILLIS));
        while (cache.size() > MAX_EINTRAEGE) {
            Schluessel aeltester = null;
            long aelteste = Long.MAX_VALUE;
            for (var eintrag : cache.entrySet()) {
                long zeit = eintrag.getValue().abfrageZeit();
                if (zeit < aelteste) {
                    aelteste = zeit;
                    aeltester = eintrag.getKey();
                }
            }
            if (aeltester == null) {
                return;
            }
            cache.remove(aeltester);
        }
    }

    public void aktualisierenAsync(Player betrachter, String zielName, UUID schluessel) {
        // Der bisherige öffentliche Einstieg bleibt erhalten; ein fremder
        // Cache-Schlüssel darf die Bindung an den Betrachter nicht aufheben.
        Schluessel gebunden = schluesselFuer(betrachter, zielName);
        if (gebunden != null) {
            aktualisierenAsync(betrachter, zielName, gebunden);
        }
    }

    private void aktualisierenAsync(Player betrachter, String zielName, Schluessel schluessel) {
        long jetzt = uhr.getAsLong();
        Eintrag vorher = cache.get(schluessel);
        if (vorher != null && jetzt - vorher.abfrageZeit() < ABFRAGE_PAUSE_MILLIS) {
            return;
        }
        Eintrag geplant = new Eintrag(vorher == null ? null : vorher.antwort(),
                vorher == null ? jetzt : vorher.antwortZeit(), jetzt);
        boolean eingetragen = vorher == null ? cache.putIfAbsent(schluessel, geplant) == null
                : cache.replace(schluessel, vorher, geplant);
        if (!eingetragen) {
            return;
        }
        begrenze(jetzt);
        String ziel = zielName == null || zielName.isBlank()
                ? (betrachter == null ? "" : betrachter.getName())
                : zielName.trim();
        try {
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    long id = kanal.naechsteGuiId();
                    UUID als = betrachter == null ? null : betrachter.getUniqueId();
                    var antwort = kanal.fragePlatzhalterAn(
                            new Protokoll.PlatzhalterAnfrage(id, als, ziel), TIMEOUT_MILLIS);
                    if (antwort != null) {
                        cache.computeIfPresent(schluessel, (key, aktiv) -> aktiv == geplant
                                ? new Eintrag(gueltig(antwort, id) ? antwort : null, uhr.getAsLong(), jetzt)
                                : aktiv);
                    }
                } catch (Exception e) {
                    LOG.debug("Platzhalter-Refresh fehlgeschlagen.", e);
                }
            });
        } catch (Exception e) {
            LOG.debug("Platzhalter-Refresh konnte nicht geplant werden.", e);
        }
    }

    private static boolean gueltig(Protokoll.PlatzhalterAntwort antwort, long anfrage) {
        return antwort.erfolg() && antwort.requestId() == anfrage
                && (!antwort.muted() || antwort.muteAblauf() > 0L)
                && (!antwort.banned() || antwort.banAblauf() > 0L)
                && (!antwort.timeouted() || antwort.timeoutAblauf() > 0L)
                && (!antwort.frozen() || antwort.freezeAblauf() > 0L);
    }

    public void vergessen(UUID spielerUuid) {
        if (spielerUuid != null) {
            cache.keySet().removeIf(key -> key.betrachter().equals(spielerUuid));
        }
    }

    private static Schluessel schluesselFuer(Player betrachter, String zielName) {
        if (betrachter == null || betrachter.getUniqueId() == null) {
            return null;
        }
        String ziel = zielName == null || zielName.isBlank() ? betrachter.getName() : zielName;
        if (ziel == null || ziel.isBlank()) {
            return null;
        }
        return new Schluessel(betrachter.getUniqueId(), ziel.trim().toLowerCase(Locale.ROOT));
    }
}

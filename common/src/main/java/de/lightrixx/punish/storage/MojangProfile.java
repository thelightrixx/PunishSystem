package de.lightrixx.punish.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/** HTTP-Abfrage und gemeinsame Fehlerpause für die Namensauflösung. */
final class MojangProfile {
    private static final Logger LOG = LoggerFactory.getLogger(MojangProfile.class);

    private MojangProfile() {
    }

    static final int MOJANG_MAX_FEHLER = 5;
    static final long MOJANG_PAUSE_MILLIS = 5L * 60L * 1000L;
    private static final AtomicInteger mojangFehler =
            new AtomicInteger();
    private static volatile long mojangOffenBis;
    private static final AtomicLong mojangHttpVersuche =
            new AtomicLong();
    private static final AtomicLong mojangGeblockt =
            new AtomicLong();
    private static volatile Function<String, Optional<UUID>> mojangStub;

    static void setMojangStubForTests(Function<String, Optional<UUID>> stub) {
        mojangStub = stub;
    }

    static void resetMojangCircuitForTests() {
        mojangFehler.set(0);
        mojangOffenBis = 0L;
        mojangHttpVersuche.set(0);
        mojangGeblockt.set(0);
    }

    static long mojangHttpVersuche() {
        return mojangHttpVersuche.get();
    }

    static long mojangGeblockteAufrufe() {
        return mojangGeblockt.get();
    }

    static int mojangFehlerZaehler() {
        return mojangFehler.get();
    }

    static String mojangCircuitStatus() {
        long offenBis = mojangOffenBis;
        long jetzt = System.currentTimeMillis();
        if (offenBis > jetzt) {
            return "OFFEN bis " + offenBis + " (Fehler=" + mojangFehler.get()
                    + ", geblockt=" + mojangGeblockt.get() + ")";
        }
        if (mojangFehler.get() > 0) {
            return "HALB-OFFEN/BEREIT (Fehler=" + mojangFehler.get() + ")";
        }
        return "GESCHLOSSEN (Fehler=0)";
    }

    static boolean mojangCircuitOffen() {
        return mojangOffenBis > System.currentTimeMillis();
    }

    private static boolean mojangCircuitAbweisen() {
        long offenBis = mojangOffenBis;
        if (offenBis <= 0) {
            return false;
        }
        long jetzt = System.currentTimeMillis();
        if (jetzt < offenBis) {
            mojangGeblockt.incrementAndGet();
            LOG.debug("Mojang-Circuit offen (noch {}ms), überspringe HTTP.", offenBis - jetzt);
            return true;
        }
        return false;
    }

    private static void mojangErfolg() {
        if (mojangFehler.getAndSet(0) != 0) {
            LOG.debug("Mojang-Circuit geschlossen (Halbversuch erfolgreich).");
        }
        mojangOffenBis = 0L;
    }

    private static void mojangFehler(String login, Exception e) {
        int fehler = mojangFehler.incrementAndGet();
        LOG.debug("Mojang-Lookup für '{}' fehlgeschlagen ({}/{}).", login, fehler, MOJANG_MAX_FEHLER, e);
        if (fehler >= MOJANG_MAX_FEHLER) {
            mojangOffenBis = System.currentTimeMillis() + MOJANG_PAUSE_MILLIS;
            LOG.warn("Mojang-Circuit öffnet nach {} Fehlern für 5 Minuten (kein HTTP, danach Halbversuch).",
                    fehler);
        }
    }

    static final int MOJANG_ANTWORT_MAX_BYTES = 8192;

    static String leseBegrenzt(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream ausgabe = new ByteArrayOutputStream();
        byte[] block = new byte[1024];
        int gelesen;
        while ((gelesen = in.read(block)) > 0) {
            if (ausgabe.size() + gelesen > maxBytes) {
                throw new IOException("Mojang-Antwort zu groß (> " + maxBytes + " Bytes).");
            }
            ausgabe.write(block, 0, gelesen);
        }
        return ausgabe.toString(StandardCharsets.UTF_8);
    }

    static Optional<UUID> mojangUuidFuer(String name) {
        if (name == null || !PlayerCache.istValiderName(name.trim())) {
            return Optional.empty();
        }
        String login = name.trim();
        if (mojangCircuitAbweisen()) {
            return Optional.empty();
        }
        Function<String, Optional<UUID>> stub = mojangStub;
        if (stub != null) {
            mojangHttpVersuche.incrementAndGet();
            try {
                Optional<UUID> ergebnis = stub.apply(login);
                if (ergebnis != null) {
                    mojangErfolg();
                    return ergebnis;
                }
                mojangErfolg();
                return Optional.empty();
            } catch (RuntimeException e) {
                mojangFehler(login, e);
                return Optional.empty();
            }
        }
        mojangHttpVersuche.incrementAndGet();
        HttpURLConnection verbindung = null;
        try {
            URL url = new URI(
                    "https://api.mojang.com/users/profiles/minecraft/" + login).toURL();
            verbindung = (HttpURLConnection) url.openConnection();
            verbindung.setRequestMethod("GET");
            verbindung.setConnectTimeout(2500);
            verbindung.setReadTimeout(2500);
            verbindung.setRequestProperty("User-Agent", "PunishSystem/vorab-lookup");
            verbindung.setInstanceFollowRedirects(false);
            int status = verbindung.getResponseCode();
            if (status == 204 || status == 404) {
                mojangErfolg();
                return Optional.empty();
            }
            if (status < 200 || status >= 300) {
                mojangFehler(login, new IllegalStateException("HTTP " + status));
                return Optional.empty();
            }
            String body;
            try (InputStream in = verbindung.getInputStream()) {
                body = leseBegrenzt(in, MOJANG_ANTWORT_MAX_BYTES);
            }

            Optional<UUID> profil = ausAntwort(body);
            mojangErfolg();
            return profil;
        } catch (IOException | URISyntaxException | RuntimeException e) {
            mojangFehler(login, e);
            return Optional.empty();
        } finally {
            if (verbindung != null) {
                verbindung.disconnect();
            }
        }
    }

    static Optional<UUID> ausAntwort(String body) {
        int idIndex = body.indexOf("\"id\"");
        if (idIndex < 0) {
            return Optional.empty();
        }
        int doppelpunkt = body.indexOf(':', idIndex);
        if (doppelpunkt < 0) { return Optional.empty(); }
        int anfang = body.indexOf('"', doppelpunkt);
        int ende = body.indexOf('"', anfang + 1);
        if (anfang < 0 || ende <= anfang + 1) {
            return Optional.empty();
        }
        String roh = body.substring(anfang + 1, ende).trim();
        if (roh.length() != 32 || !roh.matches("[0-9a-fA-F]{32}")) {
            return Optional.empty();
        }
        String uuid = roh.substring(0, 8) + "-" + roh.substring(8, 12) + "-"
                + roh.substring(12, 16) + "-" + roh.substring(16, 20) + "-" + roh.substring(20);
        return Optional.of(UUID.fromString(uuid));
    }
}

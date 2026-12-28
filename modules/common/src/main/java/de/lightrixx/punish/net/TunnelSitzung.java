package de.lightrixx.punish.net;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;

/** Frische Challenges und getrennte Richtungsschlüssel schützen beide Transportwege. */
public final class TunnelSitzung {
    private static final int MAGIC = 0x50533801;
    private static final int ANMELDUNG = 1, CHALLENGE = 2, BEWEIS = 3, BESTAETIGUNG = 4, DATEN = 5;
    // Das signierte Kennzeichen lässt 192 Zufallsbits und die v8-Anmeldelänge unverändert nutzbar.
    private static final long X25519 = 0x5053583235351901L;
    private static final int CHALLENGE_KOPF = 5 + 32;
    private static final int BEWEIS_LAENGE = 29 + 16;
    public static final int MAX_RAHMEN = Protokoll.MAX_NUTZDATEN + 256;
    public static final int DATEN_RAHMEN_BYTES = 29 + 16;
    private static final SecureRandom ZUFALL = new SecureRandom();
    private final boolean proxy;
    private final String name;
    private final byte[] hin, zurueck;
    private byte[] anfrage;
    private TunnelSchluesseltausch austausch;
    private Stand offen, aktiv;
    private long frist;

    public record Empfang(byte[] antwort, byte[] paket, boolean verbunden) { }

    private static final class Stand {
        final Object bindung = new Object();
        final byte[] id, senden, empfangen;
        long sendeSeq, empfangsSeq;
        Stand(byte[] id, byte[] senden, byte[] empfangen) {
            this.id = id;
            this.senden = senden;
            this.empfangen = empfangen;
        }
    }

    public TunnelSitzung(boolean proxy, String name, byte[] proxyZuBridge, byte[] bridgeZuProxy) {
        this.proxy = proxy;
        this.name = Objects.requireNonNull(name);
        if (name.length() > 64 || proxyZuBridge == null || bridgeZuProxy == null
                || proxyZuBridge.length != 32 || bridgeZuProxy.length != 32) {
            throw new IllegalArgumentException("Ungültiger Tunnelname oder Schlüssel.");
        }
        hin = proxyZuBridge.clone();
        zurueck = bridgeZuProxy.clone();
    }

    public synchronized boolean istBereit() { return aktiv != null; }

    /** Lokale Identität für Aufträge, die nur in dieser Sitzung gesendet werden dürfen. */
    public synchronized Object bindung() { return aktiv == null ? null : aktiv.bindung; }

    public synchronized byte[] beginnen() throws IOException {
        if (proxy) { throw new IOException("Nur eine Bridge eröffnet die Sitzung."); }
        anfrage = zufall();
        ByteBuffer.wrap(anfrage).putLong(X25519);
        offen = null;
        frist = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(ANMELDUNG);
            out.writeUTF(name);
            out.write(anfrage);
        }
        return TunnelSignatur.signieren(bytes.toByteArray(), zurueck);
    }

    /** Nur für die Auswahl des backendbezogenen Schlüssels; noch keine Authentifizierung. */
    public static String anmeldeName(byte[] rahmen) throws IOException {
        if (rahmen == null || rahmen.length > 256 || rahmen.length < 5 + 2 + 32 + 32) {
            throw new IOException("Ungültige Tunnel-Anmeldung.");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(rahmen))) {
            if (in.readInt() != MAGIC || in.readUnsignedByte() != ANMELDUNG) {
                throw new IOException("Tunnel-Anmeldung erwartet (Protokoll v8).");
            }
            String name = in.readUTF();
            if (name.isBlank() || name.length() > 64 || in.available() != 64) {
                throw new IOException("Ungültiger Tunnelname oder Anmeldelänge.");
            }
            return name;
        }
    }

    public synchronized Empfang empfangen(byte[] roh) throws IOException {
        if (roh == null || roh.length < 5 || roh.length > MAX_RAHMEN) {
            throw new IOException("Ungültige Tunnel-Rahmengröße.");
        }
        var in = new DataInputStream(new ByteArrayInputStream(roh));
        if (in.readInt() != MAGIC) { throw new IOException("Sitzungsrahmen v8 erforderlich."); }
        int typ = in.readUnsignedByte();
        if (proxy && typ == ANMELDUNG) {
            byte[] klar = TunnelSignatur.pruefenUndAbziehen(roh, zurueck);
            if (!name.equals(anmeldeName(roh))) { throw new IOException("Falscher Tunnelname."); }
            byte[] client = Arrays.copyOfRange(klar, klar.length - 32, klar.length);
            anfrage = client;
            austausch = ByteBuffer.wrap(client).getLong() == X25519 ? new TunnelSchluesseltausch() : null;
            byte[] server = austausch == null ? zufall() : austausch.oeffentlich();
            offen = austausch == null ? ableitenV8(client, server) : null;
            frist = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            return new Empfang(TunnelSignatur.signieren(ByteBuffer.allocate(CHALLENGE_KOPF + server.length)
                    .putInt(MAGIC).put((byte) CHALLENGE).put(client).put(server).array(), hin), null, false);
        }
        if (!proxy && typ == CHALLENGE) {
            byte[] klar = TunnelSignatur.pruefenUndAbziehen(roh, hin);
            if (anfrage == null || offen != null || abgelaufen() || klar.length < CHALLENGE_KOPF
                    || !MessageDigest.isEqual(anfrage, Arrays.copyOfRange(klar, 5, CHALLENGE_KOPF))) {
                throw new IOException("Veraltete oder unerwartete Tunnel-Challenge.");
            }
            byte[] server = Arrays.copyOfRange(klar, CHALLENGE_KOPF, klar.length);
            if (server.length == TunnelSchluesseltausch.LAENGE) {
                var lokal = new TunnelSchluesseltausch();
                offen = ableiten(lokal, server);
                byte[] beweis = verschluesseln(offen, BEWEIS, new byte[0]);
                byte[] rahmen = ByteBuffer.allocate(beweis.length + TunnelSchluesseltausch.LAENGE)
                        .put(beweis).put(lokal.oeffentlich()).array();
                return new Empfang(TunnelSignatur.signieren(rahmen, zurueck), null, false);
            }
            // Nur eine gültig signierte Antwort eines bisherigen v8-Proxys nutzt die alte Ableitung.
            if (server.length != 32) { throw new IOException("Ungültige Tunnel-Challenge."); }
            offen = ableitenV8(anfrage, server);
            return new Empfang(verschluesseln(offen, BEWEIS, new byte[0]), null, false);
        }
        if ((proxy && typ == BEWEIS) || (!proxy && typ == BESTAETIGUNG)) {
            if (abgelaufen()) {
                austausch = null;
                throw new IOException("Tunnel-Sitzungsbeweis ist veraltet.");
            }
            Stand kandidat = offen;
            if (proxy && austausch != null) {
                if (roh.length != BEWEIS_LAENGE + TunnelSchluesseltausch.LAENGE + TunnelSignatur.LAENGE) {
                    throw new IOException("X25519-Sitzungsbeweis erwartet.");
                }
                byte[] klar = TunnelSignatur.pruefenUndAbziehen(roh, zurueck);
                kandidat = ableiten(austausch, Arrays.copyOfRange(klar, BEWEIS_LAENGE, klar.length));
                roh = Arrays.copyOf(klar, BEWEIS_LAENGE);
            }
            if (kandidat == null || entschluesseln(kandidat, roh).length != 0) {
                throw new IOException("Tunnel-Sitzungsbeweis fehlt oder ist veraltet.");
            }
            aktiv = kandidat;
            austausch = null;
            offen = null;
            anfrage = null;
            return new Empfang(proxy ? verschluesseln(aktiv, BESTAETIGUNG, new byte[0]) : null, null, true);
        }
        if (typ != DATEN || aktiv == null) { throw new IOException("Tunnel ist nicht bestätigt."); }
        byte[] paket = entschluesseln(aktiv, roh);
        return new Empfang(null, paket.length == 0 ? null : paket, false);
    }

    public synchronized byte[] senden(byte[] paket) throws IOException {
        if (aktiv == null) { throw new IOException("Tunnel ist noch nicht bestätigt."); }
        Objects.requireNonNull(paket);
        if (paket.length > Protokoll.MAX_NUTZDATEN + 64) { throw new IOException("Tunnel-Paket zu groß."); }
        return verschluesseln(aktiv, DATEN, paket);
    }

    private boolean abgelaufen() { return System.nanoTime() - frist >= 0; }

    private Stand ableiten(TunnelSchluesseltausch lokal, byte[] gegenstelle) throws IOException {
        var k = lokal.ableiten(proxy, name, anfrage, gegenstelle, hin, zurueck);
        return new Stand(k.id(), proxy ? k.hin() : k.zurueck(), proxy ? k.zurueck() : k.hin());
    }

    private Stand ableitenV8(byte[] client, byte[] server) throws IOException {
        byte[] kontext = ("punish-session-v8:" + name + ":").getBytes(StandardCharsets.UTF_8);
        byte[] material = ByteBuffer.allocate(kontext.length + 64).put(kontext).put(client).put(server).array();
        try {
            byte[] id = Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(material), 16);
            byte[] p = hmac(material, hin), b = hmac(material, zurueck);
            return new Stand(id, proxy ? p : b, proxy ? b : p);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Sitzungsschlüssel konnten nicht abgeleitet werden.", e);
        }
    }

    private static byte[] zufall() { byte[] wert = new byte[32]; ZUFALL.nextBytes(wert); return wert; }

    private static byte[] hmac(byte[] material, byte[] key) throws java.security.GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(material);
    }

    private static byte[] verschluesseln(Stand stand, int typ, byte[] paket) throws IOException {
        if (stand.sendeSeq == Long.MAX_VALUE) { throw new IOException("Sitzungssequenz erschöpft."); }
        long seq = ++stand.sendeSeq;
        byte[] kopf = ByteBuffer.allocate(29).putInt(MAGIC).put((byte) typ).put(stand.id).putLong(seq).array();
        byte[] geheim = krypt(Cipher.ENCRYPT_MODE, stand.senden, seq, kopf, paket);
        return ByteBuffer.allocate(kopf.length + geheim.length).put(kopf).put(geheim).array();
    }

    private static byte[] entschluesseln(Stand stand, byte[] rahmen) throws IOException {
        if (rahmen.length < 45 || !MessageDigest.isEqual(stand.id, Arrays.copyOfRange(rahmen, 5, 21))) {
            throw new IOException("Falsche Tunnel-Sitzung.");
        }
        long seq = ByteBuffer.wrap(rahmen, 21, 8).getLong();
        if (seq <= stand.empfangsSeq) { throw new IOException("Tunnel-Replay verworfen."); }
        byte[] klar = krypt(Cipher.DECRYPT_MODE, stand.empfangen, seq,
                Arrays.copyOf(rahmen, 29), Arrays.copyOfRange(rahmen, 29, rahmen.length));
        stand.empfangsSeq = seq;
        return klar;
    }

    private static byte[] krypt(int modus, byte[] key, long seq, byte[] kopf, byte[] daten) throws IOException {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(modus, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(seq).array()));
            cipher.updateAAD(kopf);
            return cipher.doFinal(daten);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Tunnel-Authentifizierung fehlgeschlagen.", e);
        }
    }
}

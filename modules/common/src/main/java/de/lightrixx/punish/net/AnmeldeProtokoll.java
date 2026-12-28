package de.lightrixx.punish.net;

import java.io.ByteArrayInputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.UUID;

import static de.lightrixx.punish.net.Protokoll.HELLO;
import static de.lightrixx.punish.net.Protokoll.HELLO_ACK;
import static de.lightrixx.punish.net.Protokoll.Hello;
import static de.lightrixx.punish.net.Protokoll.HelloAck;
import static de.lightrixx.punish.net.Protokoll.VERSION;
import static de.lightrixx.punish.net.Protokoll.nachricht;

final class AnmeldeProtokoll {
    private AnmeldeProtokoll() {
    }

    static byte[] hello(String serverName, String pluginVersion, String variante,
                               boolean vollSyncAngefordert, boolean strafSnapshot) throws IOException {
        String version = kuerzeVersion(pluginVersion);
        String v = variante == null ? "" : variante.trim();
        if (v.length() > 32) {
            v = v.substring(0, 32);
        }
        String varianteFinal = v;
        String session = (strafSnapshot ? StrafSyncProtokoll.HELLO_PRAEFIX : "")
                + UUID.randomUUID();
        return nachricht(HELLO, out -> {
            out.writeInt(VERSION);
            out.writeUTF(serverName == null ? "unbekannt" : serverName);
            out.writeUTF(version);
            out.writeUTF(varianteFinal);
            out.writeUTF(session);
            if (vollSyncAngefordert) {
                out.writeBoolean(true);
            }
        });
    }

    static Hello leseHello(DataInput in) throws IOException {
        int version = in.readInt();
        String name = optionalerText(in, "unbekannt");
        String pluginVersion = optionalerText(in, "").trim();
        String variante = optionalerText(in, "").trim();
        String session = optionalerText(in, "").trim();
        return new Hello(version, name, pluginVersion, variante, session, optionalesKennzeichen(in));
    }

    private static String kuerzeVersion(String version) {
        if (version == null) {
            return "";
        }
        String getrimmt = version.trim().replace('\r', ' ').replace('\n', ' ').trim();
        return getrimmt.length() > 64 ? getrimmt.substring(0, 64) : getrimmt;
    }

    static byte[] helloAck(int proxyVersion, String kanonischerServerName,
                                  String proxyPluginVersion, String sessionId, boolean strafSnapshot) throws IOException {
        String name = kanonischerServerName == null ? "" : kanonischerServerName.trim();
        if (name.length() > 32) {
            name = name.substring(0, 32);
        }
        String finalName = name;
        String finalVersion = AnmeldeProtokoll.kuerzeVersion(proxyPluginVersion);
        String finalSession = AnmeldeProtokoll.kuerzeVersion(sessionId);
        return nachricht(HELLO_ACK, out -> {
            out.writeInt(proxyVersion);
            out.writeUTF(finalName);
            out.writeUTF(finalVersion);
            out.writeUTF(finalSession);
            if (strafSnapshot) {
                out.writeBoolean(true);
            }
        });
    }

    static int leseHelloAck(DataInput in) throws IOException {
        int version = in.readInt();
        optionalerText(in, "");
        return version;
    }

    static HelloAck leseHelloAckMitName(DataInput in) throws IOException {
        int version = in.readInt();
        String name = optionalerText(in, "").trim();
        String pluginVersion = optionalerText(in, "").trim();
        String session = optionalerText(in, "").trim();
        return new HelloAck(version, name, pluginVersion, session, optionalesKennzeichen(in));
    }

    // Alte Gegenstellen lassen ganze Felder am Ende weg. Nach dem ersten Längenbyte
    // ist ein Abbruch dagegen ein unvollständiges Paket und muss weitergereicht werden.
    private static String optionalerText(DataInput in, String ersatz) throws IOException {
        int oben;
        try {
            oben = in.readUnsignedByte();
        } catch (EOFException ende) {
            return ersatz;
        }
        int unten = in.readUnsignedByte();
        int laenge = (oben << 8) | unten;
        byte[] feld = new byte[laenge + 2];
        feld[0] = (byte) oben;
        feld[1] = (byte) unten;
        in.readFully(feld, 2, laenge);
        try (var text = new DataInputStream(new ByteArrayInputStream(feld))) {
            return text.readUTF();
        }
    }

    private static boolean optionalesKennzeichen(DataInput in) throws IOException {
        try {
            return in.readBoolean();
        } catch (EOFException ende) {
            return false;
        }
    }
}

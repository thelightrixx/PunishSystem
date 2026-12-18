package de.lightrixx.punish.velocity;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

final class VpnAnbieterListen {

    private static final String BASIS_URL = "https://raw.githubusercontent.com/disposable/cloud-ip-ranges/master/csv/";
    private static final String KOPFZEILE = "Type,Address,RetiredAt";
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ZEILEN = 250_000;
    private static final int MAX_ZEILENLAENGE = 512;
    private static final Pattern IPV4_HOST = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}/32");
    private static final Pattern IPV6_HOST = Pattern.compile("[0-9a-fA-F.]*:[0-9a-fA-F:.]*/128");

    static final Map<String, String> ANBIETER;

    static {
        var anbieter = new LinkedHashMap<String, String>();
        anbieter.put(BASIS_URL + "expressvpn.csv", "ExpressVPN");
        anbieter.put(BASIS_URL + "cyberghost.csv", "CyberGhost");
        anbieter.put(BASIS_URL + "nordvpn.csv", "NordVPN");
        anbieter.put(BASIS_URL + "surfshark.csv", "Surfshark");
        anbieter.put(BASIS_URL + "protonvpn.csv", "Proton VPN");
        anbieter.put(BASIS_URL + "mullvad.csv", "Mullvad");
        anbieter.put(BASIS_URL + "private-internet-access.csv", "Private Internet Access");
        anbieter.put(BASIS_URL + "windscribe.csv", "Windscribe");
        anbieter.put(BASIS_URL + "ipvanish.csv", "IPVanish");
        ANBIETER = Collections.unmodifiableMap(anbieter);
    }

    private VpnAnbieterListen() {
    }

    static byte[] aktiveAdressen(URI quelle, byte[] daten) throws IOException {
        if (!ANBIETER.containsKey(quelle.toString())) {
            return daten;
        }
        if (daten.length > MAX_BYTES) {
            throw new IOException("VPN-Anbieterliste überschreitet 8 MiB.");
        }
        var adressen = new StringBuilder();
        try (var reader = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(daten),
                StandardCharsets.UTF_8.newDecoder()))) {
            if (!KOPFZEILE.equals(reader.readLine())) {
                throw new IOException("Ungültige CSV-Kopfzeile in VPN-Anbieterliste.");
            }
            String zeile;
            int nummer = 1;
            while ((zeile = reader.readLine()) != null) {
                if (++nummer > MAX_ZEILEN || zeile.length() > MAX_ZEILENLAENGE) {
                    throw new IOException("VPN-Anbieterliste enthält zu viele/zu lange Zeilen.");
                }
                if (zeile.isEmpty()) {
                    continue;
                }
                String[] spalten = zeile.split(",", -1);
                if (spalten.length != 3 || !istHostAdresse(spalten[0], spalten[1])) {
                    throw new IOException("Ungültiger CSV-Eintrag in VPN-Anbieterliste, Zeile " + nummer + ".");
                }
                if (spalten[2].isEmpty()) {
                    adressen.append(spalten[1]).append('\n');
                } else {
                    try {
                        OffsetDateTime.parse(spalten[2]);
                    } catch (DateTimeParseException e) {
                        throw new IOException("Ungültiges RetiredAt in VPN-Anbieterliste, Zeile " + nummer + ".", e);
                    }
                }
            }
        }
        if (adressen.isEmpty()) {
            throw new IOException("VPN-Anbieterliste enthält keine aktiven IP-Adressen.");
        }
        return adressen.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static boolean istHostAdresse(String typ, String adresse) {
        return switch (typ) {
            case "IPv4" -> IPV4_HOST.matcher(adresse).matches();
            case "IPv6" -> IPV6_HOST.matcher(adresse).matches();
            default -> false;
        };
    }
}

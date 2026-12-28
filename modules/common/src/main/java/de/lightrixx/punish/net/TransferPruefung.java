package de.lightrixx.punish.net;

import java.util.Locale;

final class TransferPruefung {
    private TransferPruefung() {
    }

    static String normiereHash(String hash) {
        if (hash == null || hash.isBlank()) {
            return "";
        }
        String sauber = hash.trim().toLowerCase(Locale.ROOT);
        if (sauber.length() != 64 || !sauber.chars().allMatch(c ->
                (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
            throw new IllegalArgumentException("hash");
        }
        return sauber;
    }

    static String fordereHash(String hash) {
        String sauber = TransferPruefung.normiereHash(hash);
        if (sauber.isEmpty()) {
            throw new IllegalArgumentException("hash");
        }
        return sauber;
    }

    static String pruefeModellDateiname(String name) {
        if (name == null || name.isBlank() || name.length() > 64) {
            throw new IllegalArgumentException("dateiname");
        }
        String sauber = name.trim();
        if (sauber.contains("/") || sauber.contains("\\") || sauber.contains("..")) {
            throw new IllegalArgumentException("dateiname");
        }
        boolean zeichenOk = sauber.chars().allMatch(c ->
                (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                        || c == '.' || c == '_' || c == '-');
        String klein = sauber.toLowerCase(Locale.ROOT);
        if (!zeichenOk || !(klein.endsWith(".onnx") || klein.endsWith(".txt"))) {
            throw new IllegalArgumentException("dateiname");
        }
        return sauber;
    }

    static String pruefeTextDateiname(String name) {
        if (name == null || name.isBlank() || name.length() > 64) {
            throw new IllegalArgumentException("dateiname");
        }
        String sauber = name.trim();
        if (!Protokoll.TEXT_DATEINAMEN.contains(sauber)) {
            throw new IllegalArgumentException("dateiname");
        }
        return sauber;
    }

    static String normiereUpdateVariante(String variante) {
        if (variante == null || variante.isBlank()) {
            throw new IllegalArgumentException("variante");
        }
        String sauber = variante.trim().toLowerCase(Locale.ROOT);
        if (!Protokoll.UPDATE_VARIANTEN.contains(sauber)) {
            throw new IllegalArgumentException("variante");
        }
        return sauber;
    }

    static String normiereUpdateVersion(String version) {
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version");
        }
        String sauber = version.trim();
        if (sauber.length() > 64) {
            throw new IllegalArgumentException("version");
        }
        for (int i = 0; i < sauber.length(); i++) {
            char c = sauber.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_' || c == '+';
            if (!ok) {
                throw new IllegalArgumentException("version");
            }
        }
        return sauber;
    }
}

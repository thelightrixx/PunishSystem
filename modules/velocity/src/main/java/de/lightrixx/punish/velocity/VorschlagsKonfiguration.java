package de.lightrixx.punish.velocity;

import de.lightrixx.punish.core.Konfiguration;
import de.lightrixx.punish.core.Konfiguration.Vorlage;
import de.lightrixx.punish.storage.Karten;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

final class VorschlagsKonfiguration {

    private final Supplier<Map<String, Object>> abschnitt;

    VorschlagsKonfiguration(Supplier<Map<String, Object>> abschnitt) {
        this.abschnitt = abschnitt;
    }

    List<String> vorschlaegeFuer(String befehl, String feld) {
        for (String kandidat : Konfiguration.vorschlagBefehlKette(befehl)) {
            List<String> sauber = vorschlagListe(kandidat, feld);
            if (!sauber.isEmpty()) {
                return sauber;
            }
        }
        return List.of();
    }

    String empfohleneDauer(String befehl, String grund) {
        if (grund == null || grund.isBlank()) {
            return null;
        }
        String gesucht = grund.trim().toLowerCase(Locale.ROOT);
        for (String kandidat : Konfiguration.vorschlagBefehlKette(befehl)) {
            for (Map<String, String> vorlage : vorlagenRoh()) {
                String vb = vorlage.getOrDefault("befehl", "");
                String vg = vorlage.getOrDefault("grund", "");
                String vd = vorlage.getOrDefault("dauer", "");
                if (!vd.isBlank() && vb.equalsIgnoreCase(kandidat) && vg.equalsIgnoreCase(gesucht)) {
                    return vd;
                }
            }
        }
        for (Map<String, String> vorlage : vorlagenRoh()) {
            String vb = vorlage.getOrDefault("befehl", "");
            String vg = vorlage.getOrDefault("grund", "");
            String vd = vorlage.getOrDefault("dauer", "");
            if (!vd.isBlank() && (vb.isBlank() || "*".equals(vb)) && vg.equalsIgnoreCase(gesucht)) {
                return vd;
            }
        }
        return null;
    }

    Map<String, String> vorlagenFuer(String befehl) {
        Map<String, String> ergebnis = new LinkedHashMap<>();
        for (String kandidat : Konfiguration.vorschlagBefehlKette(befehl)) {
            for (Map<String, String> vorlage : vorlagenRoh()) {
                String vb = vorlage.getOrDefault("befehl", "");
                String vg = vorlage.getOrDefault("grund", "");
                String vd = vorlage.getOrDefault("dauer", "");
                if (!vd.isBlank() && vb.equalsIgnoreCase(kandidat) && !vg.isBlank()) {
                    ergebnis.putIfAbsent(vg.toLowerCase(Locale.ROOT), vd);
                }
            }
        }
        return Map.copyOf(ergebnis);
    }

    List<Vorlage> vorlagen() {
        Map<String, Object> vorschlaege = abschnitt.get();
        List<Vorlage> ergebnis = new ArrayList<>();
        for (Object roh : Karten.liste(vorschlaege, "vorlagen")) {
            Map<String, Object> eintrag = Karten.abschnitt(roh);
            if (eintrag == null) {
                continue;
            }
            String grund = Karten.text(eintrag, "grund", "").trim();
            if (grund.isEmpty()) {
                continue;
            }
            String befehl = Karten.text(eintrag, "befehl", "").trim().toLowerCase(Locale.ROOT);
            String dauer = Karten.text(eintrag, "dauer", "").trim();
            ergebnis.add(new Vorlage(befehl, grund, dauer));
        }
        return List.copyOf(ergebnis);
    }

    private List<String> vorschlagListe(String befehl, String feld) {
        Map<String, Object> vorschlaege = abschnitt.get();
        Map<String, Object> eintrag = Karten.abschnitt(vorschlaege, befehl);
        if (eintrag == null) {
            return List.of();
        }
        List<String> ergebnis = new ArrayList<>();
        for (Object roh : Karten.liste(eintrag, feld)) {
            if (roh != null && !String.valueOf(roh).isBlank()) {
                ergebnis.add(String.valueOf(roh).trim());
            }
        }
        return List.copyOf(ergebnis);
    }

    private List<Map<String, String>> vorlagenRoh() {
        Map<String, Object> vorschlaege = abschnitt.get();
        List<Map<String, String>> ergebnis = new ArrayList<>();
        for (Object roh : Karten.liste(vorschlaege, "vorlagen")) {
            Map<String, Object> eintrag = Karten.abschnitt(roh);
            if (eintrag == null) {
                continue;
            }
            Map<String, String> normiert = new HashMap<>();
            normiert.put("befehl", Karten.text(eintrag, "befehl", "").trim().toLowerCase(Locale.ROOT));
            normiert.put("grund", Karten.text(eintrag, "grund", "").trim().toLowerCase(Locale.ROOT));
            normiert.put("dauer", Karten.text(eintrag, "dauer", "").trim());
            ergebnis.add(normiert);
        }
        return ergebnis;
    }
}

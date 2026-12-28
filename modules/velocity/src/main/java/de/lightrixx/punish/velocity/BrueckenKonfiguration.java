package de.lightrixx.punish.velocity;

import de.lightrixx.punish.model.ServerScope;
import de.lightrixx.punish.storage.Karten;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

final class BrueckenKonfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(BrueckenKonfiguration.class);

    private BrueckenKonfiguration() { }

    static Map<String, String> leseSecrets(Map<String, Object> netzwerk) {
        try {
            Map<String, Object> roh = Karten.abschnitt(netzwerk, "bridge-secrets");
            Map<String, String> ergebnis = new LinkedHashMap<>();
            if (roh != null) {
                for (Map.Entry<String, Object> eintrag : roh.entrySet()) {
                    String name = ServerScope.normalisiereServerName(eintrag.getKey());
                    if (name == null) {
                        LOG.warn("netzwerk.bridge-secrets: ungültiger Servername '{}' ignoriert.",
                                eintrag.getKey());
                        continue;
                    }
                    String secret = eintrag.getValue() == null ? ""
                            : String.valueOf(eintrag.getValue()).trim();
                    if (secret.isEmpty()) {
                        continue;
                    }
                    ergebnis.put(name, secret);
                }
            }
            if (ergebnis.isEmpty()) {
                String alt = Karten.text(netzwerk, "tunnel-secret", null);
                if (alt != null && !alt.isBlank()) {
                    LOG.warn("netzwerk.tunnel-secret wird auf dem Proxy nicht mehr verwendet. "
                            + "Bitte netzwerk.bridge-secrets mit einem eigenen Secret je Bridge setzen.");
                }
            }
            return Map.copyOf(ergebnis);
        } catch (RuntimeException e) {
            LOG.warn("netzwerk.bridge-secrets konnte nicht gelesen werden.", e);
            return Map.of();
        }
    }

    /** Ersetzt nur das markierte Mapping. Zeilen außerhalb bleiben einschließlich Kommentaren unverändert. */
    static String ersetze(String text, Map<String, String> secrets) {
        var optionen = new LoaderOptions();
        optionen.setAllowDuplicateKeys(false);
        optionen.setMaxAliasesForCollections(50);
        optionen.setCodePointLimit(32 * 1024 * 1024);
        var leser = new Yaml(new SafeConstructor(optionen));
        var wurzel = leser.compose(new StringReader(text));
        var netz = feld(wurzel, "netzwerk").getValueNode();
        var paar = feld(netz, "bridge-secrets");
        if (!(paar.getValueNode() instanceof MappingNode vorher)) {
            throw new IllegalStateException("netzwerk.bridge-secrets muss ein YAML-Mapping sein.");
        }
        var normalisiert = new TreeMap<String, String>();
        if (secrets != null) {
            for (var eintrag : secrets.entrySet()) {
                var name = ServerScope.normalisiereServerName(eintrag.getKey());
                String wert = eintrag.getValue() == null ? "" : eintrag.getValue().trim();
                if (name == null || wert.isEmpty() || normalisiert.put(name, wert) != null) {
                    throw new IllegalArgumentException("Ungültige oder mehrdeutige Bridge-Zuordnung.");
                }
            }
        }
        var ausgabe = new DumperOptions();
        ausgabe.setDefaultScalarStyle(DumperOptions.ScalarStyle.DOUBLE_QUOTED);
        ausgabe.setSplitLines(false);
        var yaml = new Yaml(ausgabe);
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        // SnakeYAML zählt Unicode-Codepoints. String.substring verwendet UTF-16-Indizes.
        var marke = paar.getKeyNode().getEndMark();
        int anfang = text.indexOf(':', text.offsetByCodePoints(0, marke.getIndex())) + 1;
        var endeMarke = vorher.getEndMark();
        if (vorher.getFlowStyle() == DumperOptions.FlowStyle.BLOCK && !vorher.getValue().isEmpty()) {
            endeMarke = vorher.getValue().getLast().getValueNode().getEndMark();
        }
        int ende = text.offsetByCodePoints(0, endeMarke.getIndex());
        if (anfang <= 0 || anfang > ende) { throw new IllegalStateException("Unklarer YAML-Abschnitt."); }
        StringBuilder block = new StringBuilder();
        if (normalisiert.isEmpty() || ((MappingNode) netz).getFlowStyle() == DumperOptions.FlowStyle.FLOW) {
            block.append(' ').append(yaml.dumpAs(normalisiert, Tag.MAP,
                    DumperOptions.FlowStyle.FLOW).stripTrailing());
        } else {
            var einzug = " ".repeat(paar.getKeyNode().getStartMark().getColumn() + 2);
            normalisiert.forEach((name, wert) -> block.append(nl).append(einzug).append('"').append(name)
                    .append("\": ").append(yaml.dump(wert).stripTrailing()));
        }
        String neu = text.substring(0, anfang) + block + text.substring(ende);
        Map<?, ?> altWerte = leser.load(text);
        Map<?, ?> neuWerte = leser.load(neu);
        if (!(neuWerte.get("netzwerk") instanceof Map<?, ?> netzwerk)
                || !normalisiert.equals(netzwerk.get("bridge-secrets"))) {
            throw new IllegalStateException("Bridge-Zuordnungen konnten nicht zurückgelesen werden.");
        }
        aktualisiere(altWerte.get("netzwerk"), normalisiert);
        if (!altWerte.equals(neuWerte)) {
            throw new IllegalStateException("Setup würde weitere Einstellungen verändern.");
        }
        return neu;
    }

    @SuppressWarnings("unchecked")
    private static void aktualisiere(Object netz, Map<String, String> werte) {
        ((Map<Object, Object>) netz).put("bridge-secrets", werte);
    }

    private static NodeTuple feld(Node knoten, String name) {
        if (knoten instanceof MappingNode map) {
            for (var paar : map.getValue()) {
                if (paar.getKeyNode() instanceof ScalarNode key && name.equals(key.getValue())) { return paar; }
            }
        }
        throw new IllegalStateException("Fehlender YAML-Abschnitt " + name);
    }
}

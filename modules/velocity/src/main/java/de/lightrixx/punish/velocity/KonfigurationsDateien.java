package de.lightrixx.punish.velocity;

import de.lightrixx.punish.storage.Karten;
import de.lightrixx.punish.storage.YamlSpeicher;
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
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class KonfigurationsDateien {

    private static final Logger LOG = LoggerFactory.getLogger(KonfigurationsDateien.class);

    private static final String R_GENERAL = "/config/general.yml";
    private static final String R_MESSAGES = "/config/messages.yml";
    private static final String R_SCREENS = "/config/screens.yml";
    private static final String R_BROADCASTS = "/config/broadcasts.yml";
    private static final String VPN_QUELLEN_ERGAENZEN = "standardquellen-ergaenzen";

    private enum Abgleich { STANDARD, GENERAL, VPN }

    private static final List<String> GENERAL_KEYS = List.of(
            "prefix", "netzwerk", "befehle", "anzeige-zone", "schutz", "offline-resolution",
            "speicher", "datenschutz", "verstoesse", "warns", "limits", "bestaetigungen", "history", "mute", "tab",
            "vorschlaege", "defaults", "reports", "chatfilter", "alt-wache", "vpn-schutz", "bann-unban-antrag",
            "rang-buendel", "rang-gewicht", "update", "config-version", "strafkatalog", "discord");

    private final File datenOrdner;
    private final File configOrdner;
    private final File generalDatei;
    private final File messagesDatei;
    private final File screensDatei;
    private final File broadcastsDatei;
    private final File legacyDatei;
    private final YamlSpeicher speicher;

    KonfigurationsDateien(File datenOrdner) {
        this.datenOrdner = Objects.requireNonNull(datenOrdner, "Der Datenordner darf nicht null sein.");
        this.configOrdner = new File(datenOrdner, "config");
        this.generalDatei = new File(configOrdner, "general.yml");
        this.messagesDatei = new File(configOrdner, "messages.yml");
        this.screensDatei = new File(configOrdner, "screens.yml");
        this.broadcastsDatei = new File(configOrdner, "broadcasts.yml");
        this.legacyDatei = new File(datenOrdner, "config.yml");
        this.speicher = new SnakeYamlSpeicher();
    }

    Map<String, Object> laden(java.util.List<String> korrupt) {
        Map<String, Object> zusammen = new java.util.LinkedHashMap<>();
        zusammen = ladeDateiFuerMerge(zusammen, generalDatei, korrupt);
        zusammen = ladeDateiFuerMerge(zusammen, messagesDatei, korrupt);
        zusammen = ladeDateiFuerMerge(zusammen, screensDatei, korrupt);
        zusammen = ladeDateiFuerMerge(zusammen, broadcastsDatei, korrupt);
        try {
            Map<String, Object> defaults = ladeJarDefaults();
            if (!defaults.isEmpty()) {
                zusammen = deepMerge(defaults, zusammen);
            }
        } catch (Exception e) {
            LOG.debug("Jar-Default-Merge übersprungen.", e);
        }
        return zusammen;
    }

    void sicherstellen() {
        if (!configOrdner.exists() && !configOrdner.mkdirs() && !configOrdner.exists()) {
            LOG.warn("Der Config-Ordner {} konnte nicht angelegt werden.", configOrdner.getAbsolutePath());
        }
        sichereRessource(R_GENERAL, generalDatei);
        sichereRessource(R_MESSAGES, messagesDatei);
        sichereRessource(R_SCREENS, screensDatei);
        sichereRessource(R_BROADCASTS, broadcastsDatei);
        sichereRessource("/config/gui.yml", new File(configOrdner, "gui.yml"));
    }

    private void sichereRessource(String resourcePfad, File ziel) {
        try {
            File eltern = ziel.getParentFile();
            if (eltern != null && !eltern.exists()) {
                eltern.mkdirs();
            }
            try (InputStream in = getClass().getResourceAsStream(resourcePfad)) {
                if (in != null) {
                    if (ziel.exists()) {
                        if (Files.size(ziel.toPath()) > 64L * 1024L * 1024L) {
                            throw new java.io.IOException("Konfiguration ist zu groß: " + ziel.getName());
                        }
                        String vorher = Files.readString(ziel.toPath(), java.nio.charset.StandardCharsets.UTF_8);
                        if (R_GENERAL.equals(resourcePfad) && vorher.isBlank()) {
                            LOG.warn("Leere general.yml bleibt zur Wiederherstellung unverändert.");
                            return;
                        }
                        String vorlage = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        if (de.lightrixx.punish.storage.DateiSicherung.aktualisiereKonfiguration(ziel.toPath(),
                                vorher, ergaenzeKonfiguration(vorlage, vorher,
                                        R_GENERAL.equals(resourcePfad) ? Abgleich.GENERAL : Abgleich.STANDARD))) {
                            LOG.info("Konfiguration {} um aktuelle Standards und Kommentare ergänzt.", ziel.getName());
                        }
                    } else {
                        Files.copy(in, ziel.toPath());
                    }
                } else {
                    LOG.warn("Jar-Default {} nicht gefunden, Datei {} nicht angelegt.", resourcePfad, ziel.getName());
                }
            }
        } catch (Exception e) {
            LOG.warn("Konfiguration {} konnte nicht abgeglichen werden; vorhandene Datei bleibt erhalten.",
                    ziel.getName(), e);
        }
    }

    private static String ergaenzeKonfiguration(String vorlage, String inhalt, Abgleich abgleich) {
        if (vorlage.equals(inhalt)) {
            return inhalt;
        }
        var optionen = new LoaderOptions();
        optionen.setAllowDuplicateKeys(false);
        optionen.setMaxAliasesForCollections(50);
        optionen.setCodePointLimit(32 * 1024 * 1024);
        optionen.setProcessComments(true);
        var konstruktor = new SafeConstructor(optionen) {
            MappingNode pruefe(Node knoten) {
                if (!(knoten instanceof MappingNode mapping)
                        || !Tag.MAP.equals(knoten.getTag())) {
                    throw new IllegalArgumentException("Die Konfiguration muss ein YAML-Mapping enthalten.");
                }
                constructDocument(knoten);
                return mapping;
            }
        };
        var ausgabe = new DumperOptions();
        ausgabe.setProcessComments(true);
        ausgabe.setIndent(2);
        ausgabe.setSplitLines(false);
        ausgabe.setLineBreak(inhalt.contains("\r\n")
                ? DumperOptions.LineBreak.WIN : DumperOptions.LineBreak.UNIX);
        var yaml = new Yaml(konstruktor, new Representer(ausgabe), ausgabe, optionen);
        var standard = konstruktor.pruefe(yaml.compose(new java.io.StringReader(vorlage)));
        var aktuell = konstruktor.pruefe(yaml.compose(new java.io.StringReader(inhalt)));
        var text = new java.io.StringWriter();
        yaml.serialize(ergaenzeKnoten(standard, aktuell, abgleich), text);
        return text.toString();
    }

    private static Node ergaenzeKnoten(Node standard, Node aktuell, Abgleich abgleich) {
        uebernehmeKommentare(standard, aktuell);
        if (standard instanceof MappingNode vorlage && aktuell instanceof MappingNode vorhanden) {
            var eintraege = new java.util.LinkedHashMap<Map.Entry<Tag, String>, NodeTuple>();
            for (var eintrag : vorhanden.getValue()) {
                if (!(eintrag.getKeyNode() instanceof ScalarNode schluessel)) {
                    throw new IllegalArgumentException("Konfigurationsschlüssel müssen Skalare sein.");
                }
                eintraege.put(Map.entry(schluessel.getTag(), schluessel.getValue()), eintrag);
            }
            var zusammen = new ArrayList<NodeTuple>();
            boolean vpnQuellenErgaenzen = abgleich == Abgleich.VPN
                    && darfVpnQuellenErgaenzen(eintraege.get(Map.entry(Tag.STR, VPN_QUELLEN_ERGAENZEN)));
            boolean quellenMigriert = false;
            for (var eintrag : vorlage.getValue()) {
                var schluessel = (ScalarNode) eintrag.getKeyNode();
                var bisher = eintraege.remove(Map.entry(schluessel.getTag(), schluessel.getValue()));
                if (bisher == null) {
                    zusammen.add(eintrag);
                } else {
                    uebernehmeKommentare(eintrag.getKeyNode(), bisher.getKeyNode());
                    var naechsterAbgleich = abgleich == Abgleich.GENERAL && "vpn-schutz".equals(schluessel.getValue())
                            ? Abgleich.VPN : Abgleich.STANDARD;
                    Node wert = bisher.getValueNode();
                    if (vpnQuellenErgaenzen && "quellen".equals(schluessel.getValue())) {
                        wert = ergaenzeVpnQuellen(eintrag.getValueNode(), wert);
                        quellenMigriert = wert != bisher.getValueNode();
                    }
                    zusammen.add(new NodeTuple(bisher.getKeyNode(),
                            ergaenzeKnoten(eintrag.getValueNode(), wert, naechsterAbgleich)));
                }
            }
            zusammen.addAll(eintraege.values());
            if (quellenMigriert) {
                var vpn = new MappingNode(vorhanden.getTag(), zusammen, vorlage.getFlowStyle());
                uebernehmeKommentare(vorhanden, vpn);
                return vpn;
            }
            vorhanden.setValue(zusammen);
            vorhanden.setFlowStyle(vorlage.getFlowStyle());
        }
        return aktuell;
    }

    private static boolean darfVpnQuellenErgaenzen(NodeTuple option) {
        return option == null || !(option.getValueNode() instanceof ScalarNode wert)
                || Karten.wahr(Map.of(VPN_QUELLEN_ERGAENZEN, wert.getValue()), VPN_QUELLEN_ERGAENZEN, true);
    }

    private static Node ergaenzeVpnQuellen(Node standard, Node aktuell) {
        if (!(standard instanceof SequenceNode vorlage) || !(aktuell instanceof SequenceNode vorhanden)) {
            return aktuell;
        }
        var urls = vorhanden.getValue().stream().map(KonfigurationsDateien::yamlText).toList();
        var bisher = VpnBlocklistenDienst.BISHERIGE_QUELLEN;
        if (!urls.equals(bisher.subList(0, 3)) && !urls.equals(bisher.subList(0, 4)) && !urls.equals(bisher)) {
            return aktuell;
        }
        var zusammen = new ArrayList<>(vorhanden.getValue());
        var vorhandeneUrls = new HashSet<>(urls);
        for (Node quelle : vorlage.getValue()) {
            String url = yamlText(quelle);
            if (url != null && vorhandeneUrls.add(url)) {
                zusammen.add(quelle);
            }
        }
        if (zusammen.size() == urls.size()) {
            return aktuell;
        }
        // Ein YAML-Alias kann dieselbe Liste auch außerhalb dieses Schlüssels verwenden.
        var ausgabe = new SequenceNode(vorhanden.getTag(), zusammen, vorhanden.getFlowStyle());
        uebernehmeKommentare(vorhanden, ausgabe);
        return ausgabe;
    }

    private static String yamlText(Node wert) {
        return wert instanceof ScalarNode text && Tag.STR.equals(text.getTag()) ? text.getValue() : null;
    }

    private static void uebernehmeKommentare(Node standard, Node aktuell) {
        if (standard.getBlockComments() != null) {
            aktuell.setBlockComments(standard.getBlockComments());
        }
        if (standard.getInLineComments() != null) {
            aktuell.setInLineComments(standard.getInLineComments());
        }
        if (standard.getEndComments() != null) {
            aktuell.setEndComments(standard.getEndComments());
        }
    }

    private Map<String, Object> ladeDateiFuerMerge(Map<String, Object> ziel, File datei,
                                                  java.util.List<String> korrupt) {
        var status = speicher.ladenOhneWiederherstellung(datei);
        if (!status.dateiVorhanden() || status.fehler() || datei.equals(generalDatei) && status.daten().isEmpty()) {
            korrupt.add(datei.getName());
        }
        return deepMerge(ziel, status.daten());
    }

    void migriereLegacyFallsNoetig() {
        if (!legacyDatei.isFile()) {
            return;
        }
        Map<String, Object> alt;
        try {
            var status = YamlSpeicher.status(speicher, legacyDatei);
            if (status.fehler()) {
                throw new IllegalStateException("Die alte config.yml ist nicht vollständig lesbar.");
            }
            alt = status.daten();
        } catch (Exception e) {
            throw new IllegalStateException("Legacy-Migration abgebrochen; config.yml bleibt erhalten.", e);
        }
        if (alt == null || alt.isEmpty()) {
            sichereLegacyAlsBackup();
            return;
        }
        boolean alleNeuExistieren = generalDatei.isFile() && generalDatei.length() > 0
                && messagesDatei.isFile() && messagesDatei.length() > 0
                && screensDatei.isFile() && screensDatei.length() > 0
                && broadcastsDatei.isFile() && broadcastsDatei.length() > 0;
        if (alleNeuExistieren) {
            LOG.info("Alte config.yml gefunden, aber config/*.yml existieren bereits – "
                    + "Legacy wird nur als Backup gesichert, neue Dateien bleiben unberührt.");
            sichereLegacyAlsBackup();
            return;
        }
        LOG.info("Migriere alte config.yml nach config/general.yml, messages.yml, screens.yml, broadcasts.yml ...");
        try {
            if (!configOrdner.exists()) {
                configOrdner.mkdirs();
            }
        } catch (Exception e) {
            LOG.warn("Config-Ordner konnte nicht angelegt werden.", e);
        }
        schreibeTeilDatei(generalDatei, alt, GENERAL_KEYS);
        schreibeTeilDatei(messagesDatei, alt, List.of("messages"));
        schreibeTeilDatei(screensDatei, alt, List.of("screens"));
        schreibeTeilDatei(broadcastsDatei, alt, List.of("broadcasts"));
        sichereLegacyAlsBackup();
        LOG.info("Migration abgeschlossen – alte config.yml als Backup gesichert.");
    }

    private void schreibeTeilDatei(File ziel, Map<String, Object> quelle, List<String> topKeys) {
        if (ziel.isFile() && ziel.length() > 0) {
            try {
                var status = YamlSpeicher.status(speicher, ziel);
                if (status.fehler()) {
                    throw new IllegalStateException("Die vorhandene Teil-Datei ist nicht vollständig lesbar: " + ziel);
                }
                Map<String, Object> bestehend = status.daten();
                boolean geaendert = false;
                for (String key : topKeys) {
                    if (!bestehend.containsKey(key) && quelle.containsKey(key)) {
                        bestehend.put(key, quelle.get(key));
                        geaendert = true;
                    }
                }
                if (geaendert) {
                    speicher.speichern(bestehend, ziel);
                }
                return;
            } catch (Exception e) {
                throw new IllegalStateException("Legacy-Teil-Datei konnte nicht ergänzt werden: " + ziel, e);
            }
        }
        try {
            Map<String, Object> neu = new java.util.LinkedHashMap<>();
            for (String key : topKeys) {
                if (quelle.containsKey(key)) {
                    neu.put(key, quelle.get(key));
                }
            }
            if (!neu.isEmpty()) {
                File eltern = ziel.getParentFile();
                if (eltern != null && !eltern.exists()) {
                    eltern.mkdirs();
                }
                speicher.speichern(neu, ziel);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Legacy-Teil-Datei konnte nicht erzeugt werden: " + ziel, e);
        }
    }

    private void sichereLegacyAlsBackup() {
        try {
            File backup = new File(datenOrdner, "config.yml.vor-config-split.bak");
            if (backup.exists()) {
                backup = new File(datenOrdner,
                        "config.yml.vor-config-split-" + System.currentTimeMillis() + ".bak");
            }
            Files.move(legacyDatei.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            LOG.info("Alte config.yml nach {} gesichert.", backup.getName());
        } catch (Exception e) {
            LOG.warn("Alte config.yml konnte nicht als Backup gesichert werden.", e);
        }
    }

    static org.yaml.snakeyaml.Yaml safeYaml() {
        org.yaml.snakeyaml.LoaderOptions optionen = new org.yaml.snakeyaml.LoaderOptions();
        optionen.setAllowDuplicateKeys(false);
        optionen.setMaxAliasesForCollections(50);
        optionen.setCodePointLimit(32 * 1024 * 1024);
        return new org.yaml.snakeyaml.Yaml(new org.yaml.snakeyaml.constructor.SafeConstructor(optionen));
    }

    private Map<String, Object> ladeJarDefaults() {
        Map<String, Object> zusammen = new java.util.LinkedHashMap<>();
        for (String pfad : List.of(R_GENERAL, R_MESSAGES, R_SCREENS, R_BROADCASTS)) {
            try (InputStream in = getClass().getResourceAsStream(pfad)) {
                if (in == null) {
                    continue;
                }
                Object geladen = safeYaml().load(in);
                if (!(geladen instanceof Map)) {
                    continue;
                }
                Map<String, Object> teil = new java.util.LinkedHashMap<>();
                for (Map.Entry<?, ?> e : ((Map<?, ?>) geladen).entrySet()) {
                    if (e.getKey() != null) {
                        teil.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
                zusammen = deepMerge(zusammen, teil);
            } catch (Exception e) {
                LOG.debug("Jar-Default {} konnte nicht geladen werden.", pfad, e);
            }
        }
        return zusammen;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepMerge(Map<String, Object> defaults, Map<String, Object> aktuell) {
        Map<String, Object> ergebnis = new java.util.LinkedHashMap<>(defaults);
        if (aktuell == null) {
            return ergebnis;
        }
        for (Map.Entry<String, Object> e : aktuell.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            Object defWert = ergebnis.get(e.getKey());
            Object aktWert = e.getValue();
            if (defWert instanceof Map && aktWert instanceof Map) {
                Map<String, Object> defMap = (Map<String, Object>) defWert;
                Map<String, Object> aktMap = new java.util.LinkedHashMap<>();
                for (Map.Entry<?, ?> ae : ((Map<?, ?>) aktWert).entrySet()) {
                    if (ae.getKey() != null) {
                        aktMap.put(String.valueOf(ae.getKey()), ae.getValue());
                    }
                }
                ergebnis.put(e.getKey(), deepMerge(defMap, aktMap));
            } else {
                ergebnis.put(e.getKey(), aktWert);
            }
        }
        return ergebnis;
    }
}

package de.lightrixx.punish.bridge.chatfilter;

import de.lightrixx.punish.chatfilter.BertWordPieceTokenizer;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class OnnxToxicityServiceTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void nativeLadefehlerBleibenEinBehandelbarerChatfilterAusfall(boolean bereitsFehlgeschlagen,
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner) throws Exception {
        var datei = Files.writeString(ordner.resolve("modell.onnx"), "Modell");
        var tokenizer = BertWordPieceTokenizer.ausZeilen(
                List.of("[PAD]", "[UNK]", "[CLS]", "[SEP]"), 16);
        LinkageError ursache = bereitsFehlgeschlagen
                ? new NoClassDefFoundError("ONNX-Laufzeit zuvor nicht initialisiert")
                : new UnsatisfiedLinkError("Native ONNX-Bibliothek fehlt");
        try (var umgebung = org.mockito.Mockito.mockStatic(ai.onnxruntime.OrtEnvironment.class)) {
            umgebung.when(ai.onnxruntime.OrtEnvironment::getEnvironment).thenThrow(ursache);

            var fehler = assertThrows(de.lightrixx.punish.chatfilter.ChatfilterAusfall.class,
                    () -> {
                        try (var dienst = OnnxToxicityService.laden(datei.toFile(), tokenizer, 500)) {
                            fail("Dienst trotz fehlender Laufzeit geladen: " + dienst);
                        }
                    });

            assertSame(ursache, fehler.getCause());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "0,0,0.5", "1000,1000,0.5", "-1000,1000,1", "1000,-1000,0", "0,1,0.7310585786"
    })
    void nativeInferenzUndSoftmaxLaufenOhneExternesModell(float sauber, float toxisch, double erwartet,
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner) throws Exception {
        var datei = schreibeTestModell(sauber, toxisch, ordner);
        var tokenizer = BertWordPieceTokenizer.ausZeilen(
                List.of("[PAD]", "[UNK]", "[CLS]", "[SEP]", "hallo"), 16);
        try (var dienst = OnnxToxicityService.laden(datei.toFile(), tokenizer, 500)) {
            assertEquals(erwartet, dienst.bewerte("hallo"), 1e-9);
            assertEquals(erwartet, dienst.bewerte(""), 1e-9);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"NaN,0", "0,NaN", "Infinity,0", "0,-Infinity"})
    void nichtEndlicheLogitsWerdenAlsModellfehlerAbgewiesen(float sauber, float toxisch,
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner) throws Exception {
        var datei = schreibeTestModell(sauber, toxisch, ordner);
        var tokenizer = BertWordPieceTokenizer.ausZeilen(
                List.of("[PAD]", "[UNK]", "[CLS]", "[SEP]", "hallo"), 16);
        try (var dienst = OnnxToxicityService.laden(datei.toFile(), tokenizer, 500)) {
            assertThrows(de.lightrixx.punish.chatfilter.ChatfilterAusfall.class, () -> dienst.bewerte("hallo"));
        }
    }

    @Test
    void fehlendeLogitsWerdenAlsModellfehlerGemeldet(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner) throws Exception {
        var datei = schreibeTestModell(0, 1, ordner);
        var modell = Files.readString(datei, StandardCharsets.ISO_8859_1);
        Files.writeString(datei, modell.replace("logits", "scores"), StandardCharsets.ISO_8859_1);
        var tokenizer = BertWordPieceTokenizer.ausZeilen(List.of("[PAD]", "[UNK]", "[CLS]", "[SEP]"), 16);
        try (var dienst = OnnxToxicityService.laden(datei.toFile(), tokenizer, 500)) {
            var fehler = assertThrows(de.lightrixx.punish.chatfilter.ChatfilterAusfall.class,
                    () -> dienst.bewerte("hallo"));
            assertTrue(fehler.getMessage().contains("logits"));
        }
    }

    @Test
    void tokenizerUndAlleDreiTensorenErreichenDieNativeInferenz(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner) throws Exception {
        // Eigener ONNX-Testgraph (IR 8, Opset 13). Logits sind die Konstante 10 und
        // ReduceSum(input_ids * attention_mask + token_type_ids) mit variabler Tokenzahl.
        byte[] modell = java.util.Base64.getDecoder().decode(
                "CAhCAhANOuECCioKCWlucHV0X2lkcwoOYXR0ZW50aW9uX21hc2sSCG1hc2tpZXJ0IgNNdWwKJAoI"
                        + "bWFza2llcnQKDnRva2VuX3R5cGVfaWRzEgNpZHMiA0FkZAoXCgNpZHMSBXN1bW1lIglSZWR1Y2VT"
                        + "dW0KKgoFYmFzaXMKBXN1bW1lEgV3ZXJ0ZSIGQ29uY2F0KgsKBGF4aXMYAaABAgogCgV3ZXJ0ZRIG"
                        + "bG9naXRzIgRDYXN0KgkKAnRvGAGgAQISCGVpbmdhYmVuKg8IAQgBEAc4CkIFYmFzaXNaIQoJaW5w"
                        + "dXRfaWRzEhQKEggHEg4KAggBCggSBnRva2Vuc1omCg5hdHRlbnRpb25fbWFzaxIUChIIBxIOCgII"
                        + "AQoIEgZ0b2tlbnNaJgoOdG9rZW5fdHlwZV9pZHMSFAoSCAcSDgoCCAEKCBIGdG9rZW5zYhgKBmxv"
                        + "Z2l0cxIOCgwIARIICgIIAQoCCAI=");
        var datei = Files.write(ordner.resolve("eingaben.onnx"), modell);
        var tokenizer = BertWordPieceTokenizer.ausZeilen(
                List.of("[PAD]", "[UNK]", "[CLS]", "[SEP]", "hallo", "welt"), 16);
        try (var dienst = OnnxToxicityService.laden(datei.toFile(), tokenizer, 500)) {
            assertEquals(0.2689414214, dienst.bewerte("hallo"), 1e-9);
            assertEquals(0.5, dienst.bewerte("welt"), 1e-9);
            assertEquals(0.9820137900, dienst.bewerte("hallo welt"), 1e-9);
            assertEquals(0.0066928509, dienst.bewerte(""), 1e-9);
        }
    }

    static java.nio.file.Path schreibeTestModell(float sauber, float toxisch, java.nio.file.Path ordner)
            throws Exception {
        // ONNX IR 8: drei int64-Eingaben [1,tokens], konstante float-Logits [1,2].
        // Die letzten acht Bytes sind die beiden Logits als little-endian float32.
        byte[] modell = java.util.Base64.getDecoder().decode(
                "CAhCAhANOrQBEgt0ZXN0X2xvZ2l0c1ohCglpbnB1dF9pZHMSFAoSCAcSDgoCCAEKCBIGdG9rZW5z"
                        + "WiYKDmF0dGVudGlvbl9tYXNrEhQKEggHEg4KAggBCggSBnRva2Vuc1omCg50b2tlbl90eXBlX2lk"
                        + "cxIUChIIBxIOCgIIAQoIEgZ0b2tlbnNiGAoGbG9naXRzEg4KDAgBEggKAggBCgIIAioYCgIBAhAB"
                        + "QgZsb2dpdHNKCAAAAAAAAAAA");
        java.nio.ByteBuffer.wrap(modell, modell.length - 8, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putFloat(sauber).putFloat(toxisch);
        return Files.write(ordner.resolve("test.onnx"), modell);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"14,29,false", "14,39,false", "14,40,true", "14,51,true", "15,0,true"})
    void windowsRuntimeWirdVorDemNativenStartGeprueft(int haupt, int neben, boolean erlaubt,
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner) throws Exception {
        var datei = ordner.resolve("msvcp140.dll");
        var daten = java.nio.ByteBuffer.allocate(80).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        daten.putInt(8, 0xFEEF04BD);
        daten.putInt(12, 0x00010000);
        daten.putInt(16, (haupt << 16) | neben);
        Files.write(datei, daten.array());
        if (erlaubt) {
            assertDoesNotThrow(() -> OnnxToxicityService.pruefeWindowsRuntime(datei));
        } else {
            var fehler = assertThrows(de.lightrixx.punish.chatfilter.ChatfilterAusfall.class,
                    () -> OnnxToxicityService.pruefeWindowsRuntime(datei));
            assertTrue(fehler.getMessage().contains("14.40"));
        }
    }

    @Test
    void unlesbareRuntimeWirdNichtNativGestartet(@org.junit.jupiter.api.io.TempDir java.nio.file.Path ordner)
            throws Exception {
        var datei = ordner.resolve("msvcp140.dll");
        Files.writeString(datei, "keine Versionsressource");
        assertThrows(de.lightrixx.punish.chatfilter.ChatfilterAusfall.class,
                () -> OnnxToxicityService.pruefeWindowsRuntime(datei));
    }

    private static File modellDatei() {
        String pfad = System.getenv("PUNISH_CHATFILTER_MODELL");
        assumeTrue(pfad != null && !pfad.isBlank(), "Kein Modellpfad gesetzt (PUNISH_CHATFILTER_MODELL).");
        File datei = new File(pfad);
        assumeTrue(datei.isFile(), "Modelldatei fehlt.");
        return datei;
    }

    private static File vocabDatei() {
        String pfad = System.getenv("PUNISH_CHATFILTER_VOCAB");
        assumeTrue(pfad != null && !pfad.isBlank(), "Kein Vocab-Pfad gesetzt (PUNISH_CHATFILTER_VOCAB).");
        File datei = new File(pfad);
        assumeTrue(datei.isFile(), "Vocab-Datei fehlt.");
        return datei;
    }

    @Test
    void echteInferenz_trenntToxischUndSauber() throws Exception {
        List<String> vocab = Files.readAllLines(vocabDatei().toPath(), StandardCharsets.UTF_8);
        var tokenizer = BertWordPieceTokenizer.ausZeilen(vocab, 128);
        try (var dienst = OnnxToxicityService.laden(modellDatei(), tokenizer, 500)) {
            long start = System.nanoTime();
            double toxisch = dienst.bewerte("Verpiss dich vom Server, du Hurensohn");
            double sauber = dienst.bewerte("Hey, willkommen auf dem Server!");
            long millis = (System.nanoTime() - start) / 1_000_000L / 2;
            assertTrue(toxisch >= 0.7d, "Toxisch erwartet, war " + toxisch);
            assertTrue(sauber <= 0.3d, "Sauber erwartet, war " + sauber);
            assertTrue(millis < 150L, "Zu langsam: " + millis + "ms");
        }
    }

    @Test
    void echteInferenz_minecraftFreigabenLassenBeleidigungenWeiterPruefen() throws Exception {
        var tokenizer = BertWordPieceTokenizer.ausZeilen(
                Files.readAllLines(vocabDatei().toPath(), StandardCharsets.UTF_8), 128);
        var config = org.mockito.Mockito.mock(ChatfilterKonfiguration.class);
        org.mockito.Mockito.when(config.aktiv()).thenReturn(true);
        org.mockito.Mockito.when(config.modusFuer(org.mockito.ArgumentMatchers.any()))
                .thenReturn(ChatfilterKonfiguration.Modus.KI);
        org.mockito.Mockito.when(config.schwelle()).thenReturn(0.7d);
        org.mockito.Mockito.when(config.kiTimeoutMillis()).thenReturn(5000L);
        org.mockito.Mockito.when(config.bypassPermission()).thenReturn("punish.chatfilter.bypass");
        try (var reader = new java.io.InputStreamReader(
                java.util.Objects.requireNonNull(getClass().getResourceAsStream("/config/chatfilter.yml")),
                StandardCharsets.UTF_8)) {
            var standard = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(reader);
            org.mockito.Mockito.when(config.kiFreigaben()).thenReturn(standard.getStringList("chatfilter.ki-freigaben"));
        }
        var spieler = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        try (var filter = new ChatfilterService(config,
                new de.lightrixx.punish.chatfilter.WortlistenFilter(List.of("hurensohn")),
                OnnxToxicityService.laden(modellDatei(), tokenizer, 500),
                (uuid, name, text, treffer) -> fail("Keine nachgelagerte Meldung erwartet."))) {
            for (String text : List.of("xpfarm", "-xpfarm", "XPFARM!", "XP-Farm", "redstone", "creeper")) {
                assertTrue(filter.pruefeChat(spieler, text).isEmpty(), text);
            }
            for (String text : List.of("xpfarm du bist ein Idiot", "Du bist ein Idiot xpfarm")) {
                assertEquals(de.lightrixx.punish.chatfilter.TrefferQuelle.KI,
                        filter.pruefeChat(spieler, text).orElseThrow().quelle(), text);
            }
            assertEquals(de.lightrixx.punish.chatfilter.TrefferQuelle.WORTLISTE,
                    filter.pruefeChat(spieler, "xpfarm du Hurensohn").orElseThrow().quelle());
            assertTrue(filter.pruefeChat(spieler, "Hey, willkommen auf dem Server!").isEmpty());
        }
    }
}

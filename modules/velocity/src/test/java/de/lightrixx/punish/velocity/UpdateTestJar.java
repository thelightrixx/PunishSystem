package de.lightrixx.punish.velocity;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

final class UpdateTestJar {

    private UpdateTestJar() {
    }

    static byte[] baue(String variante, String version) throws IOException {
        boolean velocity = "velocity".equals(variante);
        String hauptklasse = velocity ? "de.lightrixx.punish.velocity.PunishVelocity"
                : "de.lightrixx.punish.bridge.PunishBridge";
        String api = variante.equals("bridge-1.21") ? "1.21" : "26.1";
        String deskriptor = velocity ? """
                {"id":"punishsystem","main":"%s","version":"%s"}
                """.formatted(hauptklasse, version) : """
                name: PunishSystemBridge
                main: %s
                version: '%s'
                api-version: '%s'
                """.formatted(hauptklasse, version, api);
        var daten = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(daten)) {
            jar.putNextEntry(eintrag(velocity ? "velocity-plugin.json" : "plugin.yml"));
            jar.write(deskriptor.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(eintrag(hauptklasse.replace('.', '/') + ".class"));
            try (var klasse = UpdateTestJar.class.getResourceAsStream("PunishVelocity.class")) {
                if (klasse == null) {
                    throw new IOException("Test-JAR kann PunishVelocity.class nicht finden.");
                }
                klasse.transferTo(jar);
            }
            jar.closeEntry();
        }
        return daten.toByteArray();
    }

    private static JarEntry eintrag(String name) {
        var eintrag = new JarEntry(name);
        eintrag.setTime(0);
        return eintrag;
    }
}

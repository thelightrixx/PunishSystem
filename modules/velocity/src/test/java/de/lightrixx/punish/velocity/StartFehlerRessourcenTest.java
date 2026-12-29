package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.IoExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class StartFehlerRessourcenTest {
    @Test
    void fehlerBeiMigrationsstatusSchliesstGeoeffnetenPool(@TempDir Path ordner) {
        var proxy = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        var mysql = mock(de.lightrixx.punish.storage.mysql.MysqlVerbindung.class);
        try (var configs = mockConstruction(VelocityKonfiguration.class, (config, context) ->
                     when(config.speicherTyp()).thenReturn(de.lightrixx.punish.storage.mysql.SpeicherTyp.MYSQL));
             var ios = mockConstruction(IoExecutor.class);
             var planer = mockConstruction(VelocityAuftragsPlaner.class);
             var verbindungen = mockStatic(de.lightrixx.punish.storage.mysql.MysqlVerbindung.class);
             var schema = mockStatic(de.lightrixx.punish.storage.mysql.MysqlSchema.class)) {
            verbindungen.when(() -> de.lightrixx.punish.storage.mysql.MysqlVerbindung.oeffnen(null)).thenReturn(mysql);
            schema.when(() -> de.lightrixx.punish.storage.mysql.MysqlSchema.migrationOffen(mysql))
                    .thenThrow(new IllegalStateException("Test-Metadatenfehler"));
            var plugin = new PunishVelocity(proxy, mock(Logger.class), ordner.resolve("plugin"));

            assertThrows(IllegalStateException.class, () -> plugin.onProxyInitialization(null));

            verify(configs.constructed().getFirst()).laden();
            verify(planer.constructed().getFirst()).alleAbbrechen();
            verify(mysql).schliessen();
            verify(ios.constructed().getFirst()).herunterfahren(15L, TimeUnit.SECONDS);
        }
    }

    @Test
    void repositoryLadefehlerSchliesstBereitsAngelegteRessourcen(@TempDir Path ordner) {
        var proxy = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        try (var configs = mockConstruction(VelocityKonfiguration.class);
             var ios = mockConstruction(IoExecutor.class);
             var planer = mockConstruction(VelocityAuftragsPlaner.class);
             var banns = mockConstruction(BanRepository.class, (bann, context) ->
                     doThrow(new IllegalStateException("Test-Ladefehler")).when(bann).laden())) {
            var plugin = new PunishVelocity(proxy, mock(Logger.class), ordner.resolve("plugin"));

            assertThrows(IllegalStateException.class, () -> plugin.onProxyInitialization(null));

            verify(configs.constructed().getFirst()).laden();
            verify(banns.constructed().getFirst()).laden();
            verify(ios.constructed().getFirst()).herunterfahren(15L, TimeUnit.SECONDS);
            verify(planer.constructed().getFirst()).alleAbbrechen();
        }
    }
}

package de.lightrixx.punish.velocity;

import de.lightrixx.punish.core.OfflineVerzeichnis;
import de.lightrixx.punish.storage.IoExecutor;
import de.lightrixx.punish.storage.SpeicherTransaktion;
import de.lightrixx.punish.storage.YamlSpeicher;
import de.lightrixx.punish.storage.mysql.MysqlSchema;
import de.lightrixx.punish.storage.mysql.MysqlVerbindung;
import de.lightrixx.punish.storage.mysql.YamlNachMysqlMigrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;

final class MysqlStartMigration {

    private static final Logger LOG = LoggerFactory.getLogger(MysqlStartMigration.class);

    private MysqlStartMigration() { }

    static void ausfuehren(boolean aktiviert, File daten, File plugin, YamlSpeicher yaml, IoExecutor io,
                           OfflineVerzeichnis verzeichnis, MysqlVerbindung mysql, int ipRetentionTage) {
        if (!MysqlSchema.sollMigrieren(mysql, aktiviert)) { return; }
        // Der Startmarker überlebt auch einen Prozessabbruch. Erst die bestätigte
        // Transaktion mit allen Daten darf ihn wieder auf fertig setzen.
        MysqlSchema.markiereMigration(mysql, MysqlSchema.MIGRATION_LAEUFT);
        int anzahl = SpeicherTransaktion.ausfuehren(io, () -> {
            int moderation = new ModerationsSpeicher(daten, yaml, io, mysql, "faelle").bereiteMigrationVor();
            moderation += new ModerationsSpeicher(daten, yaml, io, mysql, "chatfilter-pruefung").bereiteMigrationVor();
            int eintraege = YamlNachMysqlMigrator.migrieren(daten, plugin, yaml, io, verzeichnis, mysql, ipRetentionTage);
            io.ausfuehren(() -> MysqlSchema.markiereMigration(mysql, MysqlSchema.MIGRATION_FERTIG));
            return eintraege + moderation;
        });
        LOG.info("Migration mit {} Einträgen einschließlich Moderationsdaten bestätigt.", anzahl);
    }
}

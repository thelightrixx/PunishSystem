package de.lightrixx.punish.storage;

import java.io.File;
import java.util.Objects;

/** Ein Repository besitzt entweder einen YAML-Pfad samt Zugriff oder einen MySQL-Zugriff. */
final class Speicherziel<Y, M> {
    private final File pfad;
    private final Y yaml;
    private final M mysql;

    Speicherziel(File pfad, Y yaml) {
        this.pfad = Objects.requireNonNull(pfad, "Der YAML-Pfad darf nicht null sein.");
        this.yaml = Objects.requireNonNull(yaml, "Der YAML-Speicher darf nicht null sein.");
        this.mysql = null;
    }

    Speicherziel(M mysql) {
        this.mysql = Objects.requireNonNull(mysql, "Der MySQL-Zugriff darf nicht null sein.");
        this.pfad = null;
        this.yaml = null;
    }

    boolean istMysql() {
        return mysql != null;
    }

    File pfad() {
        if (pfad == null) {
            throw new IllegalStateException("Im MySQL-Modus gibt es keinen YAML-Pfad.");
        }
        return pfad;
    }

    Y yaml() {
        if (yaml == null) {
            throw new IllegalStateException("YAML-Zugriff im MySQL-Modus.");
        }
        return yaml;
    }

    M mysql() {
        if (mysql == null) {
            throw new IllegalStateException("MySQL-Zugriff im YAML-Modus.");
        }
        return mysql;
    }
}

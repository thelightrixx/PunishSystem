package de.lightrixx.punish.bridge;

import de.lightrixx.punish.core.RangBuendel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Leitet /report und /reports an den Proxy weiter.
 * Source of Truth ist das Velocity-Plugin: Die Ausführung erfolgt dort
 * (per BEFEHL_AUSFUEHREN als derselbe Spieler), die Antwort sieht der
 * Spieler direkt über die Proxy-Verbindung.
 */
public final class ReportWeiterleitung implements CommandExecutor, TabCompleter, TunnelVorschlag {

    private static final List<String> REPORTS_UNTERBEFEHLE =
            List.of("list", "offen", "alle", "info", "accept", "deny", "close", "delete");

    private final KanalClient kanal;
    private final String zielBefehl;
    private final String permission;

    public ReportWeiterleitung(KanalClient kanal, String zielBefehl) {
        this(kanal, zielBefehl, "");
    }

    public ReportWeiterleitung(KanalClient kanal, String zielBefehl, String permission) {
        this.kanal = Objects.requireNonNull(kanal, "Der Kanal darf nicht null sein.");
        this.zielBefehl = Objects.requireNonNull(zielBefehl, "Der Zielbefehl darf nicht null sein.");
        this.permission = permission == null ? "" : permission;
    }

    @Override
    public String zielBefehl() {
        return zielBefehl;
    }

    @Override
    public String recht() {
        return permission;
    }

    @Override
    public boolean darfSehen(CommandSender sender) {
        if (sender == null) {
            return false;
        }
        if (permission.isBlank()) {
            return true;
        }
        return hat(sender, permission);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, String @NotNull [] args) {
        fuehreAus(sender, args);
        return true;
    }

    @Override
    public void fuehreAus(CommandSender sender, String[] args) {
        if (!darfSehen(sender)) {
            org.slf4j.LoggerFactory.getLogger(ReportWeiterleitung.class).warn(
                    "Lokale Ablehnung /{} von {} ohne Recht {} (Proxy-Re-Check bleibt).",
                    zielBefehl, nameFuerLog(sender), permission);
            sender.sendMessage(Component.text().append(Component.text("[PunishSystem] ", NamedTextColor.RED))
                    .append(Component.text("Dazu hast du keine Berechtigung.", NamedTextColor.RED)).build());
            return;
        }
        StringBuilder zeile = new StringBuilder(zielBefehl);
        if (args != null) {
            for (String arg : args) {
                if (arg != null && !arg.isBlank()) {
                    zeile.append(' ').append(arg.trim());
                }
            }
        }
        if (!(sender instanceof Player spieler)) {
            sender.sendMessage(Component.text("[PunishSystem] Bitte diesen Befehl in der Proxy-Konsole ausführen.",
                    NamedTextColor.RED));
            return;
        }
        UUID alsUuid = spieler.getUniqueId();
        try {
            kanal.sendeBefehl(alsUuid, zeile.toString());
        } catch (Exception e) {
            sender.sendMessage(Component.text().append(Component.text("[PunishSystem] ", NamedTextColor.RED))
                    .append(Component.text("Der Report konnte nicht an den Proxy gesendet werden. "
                            + "Verbindung und Diagnose prüfen.", NamedTextColor.RED)).build());
        }
    }

    private static boolean hat(CommandSender sender, String permission) {
        if (sender == null || permission == null || permission.isBlank()) {
            return false;
        }
        try {
            return RangBuendel.gewaehrt(sender::hasPermission, permission);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(ReportWeiterleitung.class).debug("Permission-Check fehlgeschlagen.", e);
            return false;
        }
    }

    private static String nameFuerLog(CommandSender sender) {
        try {
            if (sender == null) {
                return "?";
            }
            String name = sender.getName();
            return name.isBlank() ? "?" : name;
        } catch (Exception e) {
            return "?";
        }
    }

    @Override
    public String hinweisFuer(String vorschlag, String[] args) {
        if ("reports".equalsIgnoreCase(zielBefehl) && vorschlag != null && vorschlag.trim().matches("\\d+")) {
            return "Report-ID";
        }
        String kategorie = de.lightrixx.punish.util.TabHinweis.kategorieTooltip(vorschlag);
        if (!kategorie.isBlank()) {
            return kategorie;
        }
        int position = args == null ? 0 : args.length;
        return position <= 1 ? "Spieler" : "Grund";
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, String @NotNull [] args) {
        return vorschlaege(sender, args);
    }

    @Override
    public List<String> vorschlaege(CommandSender sender, String[] args) {
        if (!darfSehen(sender)) {
            return List.of();
        }
        if (args == null || args.length <= 1) {
            String prefix = args == null || args.length == 0 ? "" : args[0];
            if ("reports".equalsIgnoreCase(zielBefehl)) {
                return filtere(REPORTS_UNTERBEFEHLE, prefix);
            }
            return SpielerVorschlaege.onlineNamen(sender, prefix);
        }
        if ("reports".equalsIgnoreCase(zielBefehl) && args.length == 2
                && "list".equalsIgnoreCase(args[0])) {
            return filtere(List.of("offen", "alle"), args[1]);
        }
        return List.of();
    }

    private static List<String> filtere(List<String> vorschlaege, String prefix) {
        if (vorschlaege == null || vorschlaege.isEmpty()) {
            return List.of();
        }
        if (prefix == null || prefix.isEmpty()) {
            return new ArrayList<>(vorschlaege);
        }
        String vergleich = prefix.toLowerCase(Locale.ROOT);
        List<String> ergebnis = new ArrayList<>();
        for (String vorschlag : vorschlaege) {
            if (vorschlag != null && vorschlag.toLowerCase(Locale.ROOT).startsWith(vergleich)) {
                ergebnis.add(vorschlag);
            }
        }
        return ergebnis;
    }
}

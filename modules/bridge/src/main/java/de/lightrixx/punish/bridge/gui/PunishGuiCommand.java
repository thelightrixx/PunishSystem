package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.bridge.BridgeBefehlWeiterleitung;
import de.lightrixx.punish.bridge.SpielerVorschlaege;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;

public final class PunishGuiCommand implements CommandExecutor, TabCompleter,
        de.lightrixx.punish.bridge.TunnelVorschlag {

    private final GuiManager manager;
    private final boolean dossierModus;

    public PunishGuiCommand(GuiManager manager) {
        this(manager, false);
    }

    public PunishGuiCommand(GuiManager manager, boolean dossierModus) {
        this.manager = Objects.requireNonNull(manager, "Der Manager darf nicht null sein.");
        this.dossierModus = dossierModus;
    }

    @Override
    public String zielBefehl() {
        return dossierModus ? "punish-dossier" : "punish-gui";
    }

    @Override
    public String recht() {
        return "punish.gui";
    }

    @Override
    public boolean darfSehen(CommandSender sender) {
        return sender instanceof Player && BridgeBefehlWeiterleitung.hat(sender, recht());
    }

    @Override
    public String hinweisFuer(String vorschlag, String[] args) {
        return "Spieler";
    }

    @Override
    public void sendeAbweisung(CommandSender sender) {
        if (sender == null) {
            return;
        }
        try {
            if (!(sender instanceof Player)) {
                sender.sendMessage(prefixHinweis("Dieser Befehl kann nur von einem Spieler ausgeführt werden."));
                return;
            }
            sender.sendMessage(prefixHinweis("Dazu hast du keine Berechtigung."));
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(PunishGuiCommand.class).debug("Abweisung konnte nicht gesendet werden.", e);
        }
    }

    private static Component prefixHinweis(String text) {
        return Component.text().append(Component.text("[PunishSystem] ", NamedTextColor.RED))
                .append(Component.text(text, NamedTextColor.RED)).build();
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(prefixHinweis("Dieser Befehl kann nur von einem Spieler ausgeführt werden."));
            return true;
        }
        fuehreAus(sender, args);
        return true;
    }

    @Override
    public void fuehreAus(CommandSender sender, String[] args) {
        if (!(sender instanceof Player spieler)) {
            return;
        }
        if (!darfSehen(sender)) {
            sendeAbweisung(sender);
            return;
        }
        if (!dossierModus && args != null && args.length == 1 && "--dialog".equals(args[0])) {
            manager.zentrale(spieler, "", true);
            return;
        }
        String startZiel = args != null && args.length >= 1 && args[0] != null && !args[0].isBlank()
                ? args[0].trim() : null;
        if (dossierModus) {
            if (startZiel == null) {
                spieler.sendMessage(prefixHinweis("Verwendung: /punish-dossier <Spieler>"));
                return;
            }
            manager.spielerakte(spieler, startZiel);
            return;
        }
        manager.pruefeRechteUndOeffne(spieler, () -> manager.starteNeu(spieler, startZiel));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, String @NotNull [] args) {
        return vorschlaege(sender, args);
    }

    @Override
    public List<String> vorschlaege(CommandSender sender, String[] args) {
        if (!(sender instanceof Player spieler) || !darfSehen(sender) || args == null || args.length > 1) {
            return List.of();
        }
        String prefix = args.length == 0 ? "" : args[0];
        return SpielerVorschlaege.onlineNamen(spieler, prefix);
    }
}

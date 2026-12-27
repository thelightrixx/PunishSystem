package de.lightrixx.punish.bridge;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import de.lightrixx.punish.util.TabHinweis;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.command.CommandSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class BridgeBrigadierBefehle {

    private static final Logger LOG =
            LoggerFactory.getLogger(BridgeBrigadierBefehle.class);

    private BridgeBrigadierBefehle() {
    }

    public record Eintrag(String name, Collection<String> aliase, String beschreibung,
                          TunnelVorschlag tunnel) {
    }

    public static void registrieren(Commands registrar, Collection<Eintrag> eintraege) {
        registrieren(registrar, eintraege, true);
    }

    public static void registrieren(Commands registrar, Collection<Eintrag> eintraege, boolean ueberschreiben) {
        if (registrar == null || eintraege == null || eintraege.isEmpty()) {
            return;
        }
        for (Eintrag eintrag : eintraege) {
            if (eintrag == null || eintrag.name() == null || eintrag.name().isBlank()
                    || eintrag.tunnel() == null) {
                continue;
            }
            try {
                registriere(registrar, eintrag, ueberschreiben);
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("Brigadier-Registrierung für /{} fehlgeschlagen (Legacy-TAB bleibt aktiv).",
                        eintrag.name(), e);
            }
        }
    }

    private static void registriere(Commands registrar, Eintrag eintrag, boolean ueberschreiben) {
        RequiredArgumentBuilder<CommandSourceStack, String> rest =
                RequiredArgumentBuilder.<CommandSourceStack, String>argument("rest", StringArgumentType.greedyString())
                        .suggests((ctx, builder) -> vorschlaege(eintrag, ctx, builder))
                        .executes(ctx -> ausfuehren(eintrag, ctx, true));
        LiteralArgumentBuilder<CommandSourceStack> knoten = Commands.literal(eintrag.name())
                .requires(quelle -> sichtbar(eintrag, quelle))
                .then(rest)
                .executes(ctx -> ausfuehren(eintrag, ctx, false));
        LiteralCommandNode<CommandSourceStack> node = knoten.build();
        // plugin.yml und Legacy-Befehle können denselben Alias wie „banip“ belegen.
        var aliase = new LinkedHashSet<String>();
        if (eintrag.aliase() != null) {
            for (String alias : eintrag.aliase()) {
                if (alias != null && !alias.isBlank()) aliase.add(alias.trim());
            }
        }
        if (ueberschreiben) aliase.addAll(ueberschreibAliase(eintrag.name()));
        String beschreibung = eintrag.beschreibung() == null ? "" : eintrag.beschreibung();
        try {
            registrar.register(node, beschreibung, List.copyOf(aliase));
        } catch (IllegalArgumentException e) {
            LOG.warn("Registrierung von /{} mit Aliasen fehlgeschlagen ({}), versuche ohne Aliase.",
                    eintrag.name(), e.getMessage());
            registrar.register(node, beschreibung, List.of());
        }
        if (ueberschreiben && istStrafBefehl(eintrag.name())) {
            List<String> namen = new ArrayList<>();
            namen.add(eintrag.name());
            aliase.stream().filter(alias -> !alias.contains(":")).forEach(namen::add);
            for (String name : namen) {
                for (String praefix : List.of("", "minecraft:", "bukkit:", "essentials:")) {
                    var uebernahme = new LiteralCommandNode<>(praefix + name, node.getCommand(),
                            node.getRequirement(), node.getRedirect(), node.getRedirectModifier(), node.isFork());
                    node.getChildren().forEach(uebernahme::addChild);
                    registrar.register(uebernahme, beschreibung, List.of());
                }
            }
        }
        LOG.debug("Brigadier-Command /{} registriert ({} Aliase).", eintrag.name(), aliase.size());
    }

    private static boolean sichtbar(Eintrag eintrag, CommandSourceStack quelle) {
        try {
            return eintrag.tunnel().darfSehen(quelle.getSender());
        } catch (RuntimeException | LinkageError e) {
            LOG.debug("Sichtbarkeit von /{} konnte nicht geprüft werden.", eintrag.name(), e);
            return false;
        }
    }

    private static int ausfuehren(Eintrag eintrag, CommandContext<CommandSourceStack> kontext, boolean mitArgumenten) {
        try {
            CommandSender sender = kontext.getSource().getSender();
            TunnelVorschlag tunnel = eintrag.tunnel();
            // Berechtigungen können sich seit dem Parsen des Befehls geändert haben.
            if (!tunnel.darfSehen(sender)) {
                tunnel.sendeAbweisung(sender);
                return 0;
            }
            String[] argumente = mitArgumenten ? zuArgs(kontext.getArgument("rest", String.class)) : new String[0];
            tunnel.fuehreAus(sender, argumente);
            return 1;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Brigadier konnte /{} nicht ausführen.", eintrag.name(), e);
            return 0;
        }
    }

    private static CompletableFuture<Suggestions> vorschlaege(Eintrag eintrag,
            CommandContext<CommandSourceStack> kontext, SuggestionsBuilder builder) {
        try {
            CommandSender sender = kontext.getSource().getSender();
            TunnelVorschlag tunnel = eintrag.tunnel();
            if (!tunnel.darfSehen(sender)) return builder.buildFuture();
            String roh = builder.getRemaining();
            String[] teile = TabHinweis.teile(roh);
            List<String> vorschlaege = tunnel.vorschlaege(sender, teile);
            if (vorschlaege == null || vorschlaege.isEmpty()) return builder.buildFuture();

            var ergebnis = builder.createOffset(builder.getStart() + TabHinweis.praefixFuer(roh).length());
            for (String vorschlag : vorschlaege) {
                if (vorschlag == null) continue;
                try {
                    String hinweis = tunnel.hinweisFuer(vorschlag, teile);
                    if (hinweis != null && !hinweis.isBlank()) {
                        ergebnis.suggest(vorschlag, () -> hinweis);
                        continue;
                    }
                } catch (RuntimeException | LinkageError e) {
                    LOG.trace("TAB-Hinweis für /{} konnte nicht gelesen werden.", eintrag.name(), e);
                }
                ergebnis.suggest(vorschlag);
            }
            return ergebnis.buildFuture();
        } catch (RuntimeException | LinkageError e) {
            LOG.debug("TAB-Vorschläge für /{} konnten nicht ermittelt werden.", eintrag.name(), e);
            return builder.buildFuture();
        }
    }

    private static boolean istStrafBefehl(String name) {
        return switch (name) {
            case "ban", "permabann", "ban-ip", "unban-ip", "ban-all",
                    "kick", "kick-ip", "kick-all", "pardon", "pardon-all",
                    "mute", "unmute", "mute-ip", "unmute-ip", "mute-all", "unmute-all",
                    "timeout", "untimeout", "timeout-ip", "untimeout-ip", "timeout-all", "untimeout-all",
                    "freeze", "unfreeze", "warn", "verstoss" -> true;
            default -> false;
        };
    }

    private static List<String> ueberschreibAliase(String name) {
        return switch (name) {
            case "ban" -> List.of("eban", "tempban", "etempban");
            case "ban-ip" -> List.of("banip", "ebanip", "tempbanip", "etempbanip");
            case "unban-ip" -> List.of("unbanip", "eunbanip", "pardon-ip");
            case "mute" -> List.of("emute");
            case "kick" -> List.of("ekick");
            case "kick-all" -> List.of("kickall", "ekickall");
            case "pardon" -> List.of("eunban");
            default -> List.of();
        };
    }

    static String[] zuArgs(String rest) {
        if (rest == null || rest.isBlank()) {
            return new String[0];
        }
        List<String> teile = new ArrayList<>();
        for (String token : rest.trim().split("\\s+")) {
            if (token != null && ! token.isEmpty()) {
                teile.add(token);
            }
        }
        return teile.toArray(new String[0]);
    }
}

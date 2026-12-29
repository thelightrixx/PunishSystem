package de.lightrixx.punish.bridge;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;

class BrigadierHinweisTest {

    @ParameterizedTest
    @CsvSource({"kick,ekick,true", "ban,tempban,true", "ban-ip,banip,true", "unban-ip,pardon-ip,true",
            "mute,emute,true", "pardon,unban,true", "kick-all,kickall,true",
            "kick,ekick,false", "ban,tempban,false", "ban-ip,banip,false", "unban-ip,pardon-ip,false",
            "mute,emute,false", "pardon,unban,false", "kick-all,kickall,false"})
    void strafBefehleVerdraengenFremdeBefehleNurBeiAktivemSchalter(
            String name, String alias, boolean ueberschreiben) throws Exception {
        var registrar = mock(Commands.class);
        var tunnel = mock(TunnelVorschlag.class);
        var sender = mock(CommandSender.class);
        var quelle = mock(CommandSourceStack.class);
        when(quelle.getSender()).thenReturn(sender);
        when(tunnel.darfSehen(sender)).thenReturn(true);
        var knoten = new LinkedHashMap<String, LiteralCommandNode<CommandSourceStack>>();
        var labels = List.of(name, alias, "minecraft:" + name, "essentials:" + name,
                "bukkit:" + name, "essentials:" + alias, "minecraft:" + alias);
        for (String label : labels) {
            knoten.put(label, Commands.literal(label).executes(ctx -> 17)
                    .then(Commands.argument("alt", StringArgumentType.greedyString()).executes(ctx -> 17)).build());
        }
        doAnswer(aufruf -> {
            LiteralCommandNode<CommandSourceStack> node = aufruf.getArgument(0);
            Collection<String> aliase = aufruf.getArgument(2);
            knoten.put(node.getLiteral(), node);
            for (String andererName : aliase) {
                var aliasKnoten = new LiteralCommandNode<>(andererName, node.getCommand(),
                        node.getRequirement(), node.getRedirect(), node.getRedirectModifier(), node.isFork());
                node.getChildren().forEach(aliasKnoten::addChild);
                knoten.putIfAbsent(andererName, aliasKnoten);
            }
            return java.util.Set.of(node.getLiteral());
        }).when(registrar).register(any(), anyString(), anyCollection());

        BridgeBrigadierBefehle.registrieren(registrar, List.of(
                new BridgeBrigadierBefehle.Eintrag(name,
                        name.equals("pardon") ? List.of("unban", "punish:pardon", "punish:unban")
                                : List.of("punish:" + name), "Test", tunnel)), ueberschreiben);

        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        knoten.values().forEach(dispatcher.getRoot()::addChild);
        var erwartetePunishNamen = name.equals("pardon")
                ? java.util.Set.of("punish:pardon", "punish:unban") : java.util.Set.of("punish:" + name);
        var vorschlaege = dispatcher.getCompletionSuggestions(dispatcher.parse("punish:", quelle)).get();
        assertEquals(erwartetePunishNamen, vorschlaege.getList().stream()
                .map(com.mojang.brigadier.suggestion.Suggestion::getText)
                .collect(java.util.stream.Collectors.toSet()));
        for (String label : labels) {
            assertEquals(label, knoten.get(label).getLiteral());
            assertEquals(ueberschreiben || label.equals(name) ? 1 : 17,
                    dispatcher.execute(label + " Notch Grund", quelle));
        }
        verify(tunnel, times(ueberschreiben ? labels.size() : 1))
                .fuehreAus(eq(sender), aryEq(new String[]{"Notch", "Grund"}));

        clearInvocations(tunnel);
        when(tunnel.darfSehen(sender)).thenReturn(false);
        for (String label : labels) {
            if (ueberschreiben || label.equals(name)) {
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(label + " Notch", quelle));
            } else {
                assertEquals(17, dispatcher.execute(label + " Notch", quelle));
            }
        }
        verify(tunnel, never()).fuehreAus(any(), any());
    }

    private CommandDispatcher<CommandSourceStack> dispatcherFuer(TunnelVorschlag tunnel) {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var registrar = mock(Commands.class);
        doAnswer(aufruf -> {
            LiteralCommandNode<CommandSourceStack> node = aufruf.getArgument(0);
            dispatcher.getRoot().addChild(node);
            return Set.of(node.getLiteral());
        }).when(registrar).register(any(), anyString(), anyCollection());
        BridgeBrigadierBefehle.registrieren(registrar, List.of(
                new BridgeBrigadierBefehle.Eintrag("ban", List.of(), "Test", tunnel)), false);
        return dispatcher;
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"ban", "ban Notch Grund"})
    void fehlendeRechteNachParsenVerhindernAusfuehrung(String befehl) throws Exception {
        var quelle = mock(CommandSourceStack.class);
        var sender = mock(CommandSender.class);
        when(quelle.getSender()).thenReturn(sender);
        var tunnel = mock(TunnelVorschlag.class);
        when(tunnel.darfSehen(sender)).thenReturn(true);
        var dispatcher = dispatcherFuer(tunnel);
        var geparst = dispatcher.parse(befehl, quelle);
        when(tunnel.darfSehen(sender)).thenReturn(false);
        assertEquals(0, dispatcher.execute(geparst));
        verify(tunnel).sendeAbweisung(sender);
        verify(tunnel, never()).fuehreAus(any(), any());
    }

    @Test
    void fehlerBeiVorschlaegenOderAusfuehrungMeldenKeinenErfolg() throws Exception {
        var quelle = mock(CommandSourceStack.class);
        var sender = mock(CommandSender.class);
        when(quelle.getSender()).thenReturn(sender);
        var tunnel = mock(TunnelVorschlag.class);
        when(tunnel.darfSehen(sender)).thenReturn(true);
        when(tunnel.vorschlaege(eq(sender), any())).thenThrow(new IllegalStateException());
        doThrow(new IllegalStateException()).when(tunnel).fuehreAus(eq(sender), any());
        var dispatcher = dispatcherFuer(tunnel);
        assertTrue(dispatcher.getCompletionSuggestions(dispatcher.parse("ban No", quelle)).get().isEmpty());
        assertEquals(0, dispatcher.execute("ban Notch", quelle));
        assertEquals(0, dispatcher.execute("ban", quelle));
        when(tunnel.darfSehen(sender)).thenThrow(new IllegalStateException());
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("ban", quelle));
        verify(tunnel, times(2)).fuehreAus(eq(sender), any());
    }

    private BridgeBefehlWeiterleitung tunnelFuer(String ziel) {
        KanalClient kanal = mock(KanalClient.class);
        return new BridgeBefehlWeiterleitung(kanal, ziel, "punish.test", true, null);
    }

    @ParameterizedTest
    @CsvSource({"verstoss, add Steve Spam im Chat, ''", "verstoss, add Steve Spam im Chat, l",
            "punish-edit, verstoss Steve 2 grund=Spam im Chat, ''",
            "punish-edit, verstoss Steve 2 grund=Spam im Chat, l"})
    void verstossStufenStehenAmEndeDesGrundes(String name, String rest, String praefix) throws Exception {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var registrar = mock(Commands.class);
        var sender = mock(CommandSender.class);
        var quelle = mock(CommandSourceStack.class);
        when(quelle.getSender()).thenReturn(sender);
        when(sender.hasPermission(anyString())).thenReturn(true);
        doAnswer(aufruf -> {
            LiteralCommandNode<CommandSourceStack> node = aufruf.getArgument(0);
            dispatcher.getRoot().addChild(node);
            return Set.of(node.getLiteral());
        }).when(registrar).register(any(), anyString(), anyCollection());
        BridgeBrigadierBefehle.registrieren(registrar,
                List.of(new BridgeBrigadierBefehle.Eintrag(name, List.of(), "Test", tunnelFuer(name))), false);

        String basis = name + " " + rest + " ";
        String eingabe = basis + praefix;
        var stufen = dispatcher.getCompletionSuggestions(dispatcher.parse(eingabe, quelle)).get().getList().stream()
                .filter(vorschlag -> vorschlag.getText().startsWith("level="))
                .map(vorschlag -> vorschlag.apply(eingabe))
                .collect(Collectors.toSet());
        assertEquals(Set.of(basis + "level=low", basis + "level=medium", basis + "level=high"), stufen);
    }

    @Test
    @DisplayName("Ban-Hinweise folgen der Argument-Position")
    void banHinweiseNachPosition() {
        BridgeBefehlWeiterleitung ban = tunnelFuer("ban");
        assertEquals("Spieler", ban.hinweisFuer("Notch", new String[]{"No"}));
        assertEquals("Dauer", ban.hinweisFuer("7d", new String[]{"Notch", "7"}));
        assertEquals("Grund", ban.hinweisFuer("Cheating", new String[]{"Notch", "7d", "Che"}));
        assertEquals("Gültigkeit: ganzes Netzwerk",
                ban.hinweisFuer("--global", new String[]{"Notch", "7d", "Cheating", ""}));
        assertEquals("Still: keine Broadcasts",
                ban.hinweisFuer("-s", new String[]{"Notch", "7d", "Cheating", ""}));
    }

    @Test
    @DisplayName("Entstrafe-Hinweise benennen die aktive Sperre")
    void entstrafeHinweise() {
        assertEquals("Aktive Sperre", tunnelFuer("pardon").hinweisFuer("Notch", new String[]{""}));
        assertEquals("Aktive Stummschaltung",
                tunnelFuer("unmute").hinweisFuer("Notch", new String[]{""}));
        assertEquals("Aktive IP-Sperre",
                tunnelFuer("unban-ip").hinweisFuer("1.2.3.4", new String[]{""}));
    }

    @Test
    @DisplayName("Massen- und Sonderbefehle haben eigene Hinweise")
    void massenUndSonderHinweise() {
        assertEquals("Dauer", tunnelFuer("ban-all").hinweisFuer("7d", new String[]{"7"}));
        assertEquals("Bestätigung erforderlich",
                tunnelFuer("ban-all").hinweisFuer("confirm", new String[]{"7d", "con"}));
        assertEquals("Hinzufügen",
                tunnelFuer("verstoss").hinweisFuer("add", new String[]{"a"}));
        assertEquals("Spieler",
                tunnelFuer("verstoss").hinweisFuer("Notch", new String[]{"add", "No"}));
        assertEquals("Eigene Daten",
                tunnelFuer("punish-status").hinweisFuer("self", new String[]{"s"}));
        assertEquals("Spieler oder IP",
                tunnelFuer("punish-delete-ip").hinweisFuer("Notch", new String[]{"No"}));
    }

    @Test
    @DisplayName("Brigadier-Aliase enthalten keine doppelten Namen")
    void brigadierAliaseOhneDuplikate() {
        var registrar = mock(Commands.class);
        var tunnel = mock(TunnelVorschlag.class);

        BridgeBrigadierBefehle.registrieren(registrar, List.of(
                new BridgeBrigadierBefehle.Eintrag("ban-ip",
                        List.of("banip", "punish:ban-ip", "punish:banip"), "Test", tunnel),
                new BridgeBrigadierBefehle.Eintrag("unban-ip",
                        List.of("unbanip", "punish:unban-ip", "punish:unbanip"), "Test", tunnel)));

        ArgumentCaptor<Collection<String>> captor = ArgumentCaptor.captor();
        verify(registrar, atLeastOnce()).register(any(), anyString(), captor.capture());
        for (Collection<?> aliase : captor.getAllValues()) {
            List<String> namen = aliase.stream().filter(Objects::nonNull)
                    .map(Object::toString).map(String::trim)
                    .filter(name -> !name.isEmpty()).toList();
            assertEquals(namen.size(), new HashSet<>(namen).size(),
                    "Doppelte Aliase würden die Brigadier-Registrierung abbrechen: " + namen);
        }
    }

    @Test
    void katalogOhneKonfigurationLiefertKeineRegeln() {
        var katalog = new BridgeBefehlWeiterleitung(mock(KanalClient.class), "punish-katalog", "", false);
        assertTrue(katalog.vorschlaege(mock(CommandSender.class), new String[]{"Steve", ""}).isEmpty());
    }

    @Test
    @DisplayName("zuArgs teilt Brigadier-Rest robust")
    void zuArgsRobust() {
        assertArrayEquals(new String[0], BridgeBrigadierBefehle.zuArgs(null));
        assertArrayEquals(new String[0], BridgeBrigadierBefehle.zuArgs("   "));
        assertArrayEquals(new String[]{"Notch", "7d", "Cheating"},
                BridgeBrigadierBefehle.zuArgs("Notch  7d Cheating "));
    }
}

package de.lightrixx.punish.bridge;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;

import org.bukkit.command.PluginCommand;
import org.bukkit.command.PluginCommandYamlParser;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

class VorlagenAliasTest {
    @ParameterizedTest
    @ValueSource(strings = {"punish", "ps"})
    void vorlagenAliasVerwendetDasselbeZielRechtUndTab(String label) throws Exception {
        var plugin = mock(Plugin.class);
        try (var input = getClass().getResourceAsStream("/plugin.yml")) {
            when(plugin.getDescription()).thenReturn(new PluginDescriptionFile(input));
        }
        when(plugin.isEnabled()).thenReturn(true);
        var commands = PluginCommandYamlParser.parse(plugin);
        var command =
                (PluginCommand)
                        commands.stream()
                                .filter(entry -> entry.getName().equals("punish"))
                                .findFirst()
                                .orElseThrow();
        assertEquals(List.of("ps"), command.getAliases());
        assertTrue(
                commands.stream()
                        .filter(entry -> entry != command)
                        .noneMatch(entry -> entry.getAliases().contains("ps")));
        assertEquals("punish.templates", command.getPermission());
        var player = mock(Player.class);
        assertFalse(command.testPermissionSilent(player));
        when(player.hasPermission("punish.templates")).thenReturn(true);
        assertTrue(command.testPermissionSilent(player));
        var tunnel = mock(TabExecutor.class);
        when(tunnel.onCommand(any(), any(), anyString(), any())).thenReturn(true);
        when(tunnel.onTabComplete(any(), any(), anyString(), any()))
                .thenReturn(List.of("Cheating"));
        command.setExecutor(tunnel);
        command.setTabCompleter(tunnel);
        assertTrue(command.execute(player, label, new String[] {"Steve", "Cheating", "--global"}));
        verify(tunnel)
                .onCommand(
                        eq(player),
                        eq(command),
                        eq(label),
                        aryEq(new String[] {"Steve", "Cheating", "--global"}));
        assertEquals(
                List.of("Cheating"),
                command.tabComplete(player, label, new String[] {"Steve", "Ch"}));
        verify(tunnel)
                .onTabComplete(
                        eq(player), eq(command), eq(label), aryEq(new String[] {"Steve", "Ch"}));
    }
}

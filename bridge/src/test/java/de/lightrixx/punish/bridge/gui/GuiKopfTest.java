package de.lightrixx.punish.bridge.gui;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.SkullMeta;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class GuiKopfTest {
    @Test
    void spielerseiteLoestKeineUnbekanntenProfileSynchronAuf() {
        var online = mock(Player.class);
        var bekannt = mock(OfflinePlayer.class);
        var meta = mock(SkullMeta.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Name0")).thenReturn(online);
            bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Name1")).thenReturn(bekannt);
            for (int i = 0; i < 45; i++) {
                GuiMenues.setzeKopf(meta, "Name" + i);
            }
            verify(meta).setOwningPlayer(online);
            verify(meta).setOwningPlayer(bekannt);
            verifyNoMoreInteractions(meta);
            bukkit.verify(() -> Bukkit.getOfflinePlayerIfCached(anyString()), times(44));
            bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
        }
    }
}

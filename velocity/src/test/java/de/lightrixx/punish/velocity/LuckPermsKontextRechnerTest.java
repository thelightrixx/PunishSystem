package de.lightrixx.punish.velocity;

import com.velocitypowered.api.proxy.Player;
import de.lightrixx.punish.model.MuteRecord;
import de.lightrixx.punish.storage.BanRepository;
import de.lightrixx.punish.storage.MuteRepository;
import de.lightrixx.punish.storage.TimeoutRepository;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.ContextCalculator;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LuckPermsKontextRechnerTest {
    @Test
    void registriertBerechnetUndEntferntKontexteMitEchterApi() {
        var api = mock(LuckPerms.class, RETURNS_DEEP_STUBS);
        var mutes = mock(MuteRepository.class);
        var player = mock(Player.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        try (var provider = mockStatic(LuckPermsProvider.class)) {
            provider.when(LuckPermsProvider::get).thenReturn(api);
            var rechner = new LuckPermsKontextRechner(mock(Logger.class), mock(BanRepository.class),
                    mutes, mock(TimeoutRepository.class));
            rechner.register();
            assertTrue(rechner.isRegistered());
            var captor = org.mockito.ArgumentCaptor.forClass(ContextCalculator.class);
            verify(api.getContextManager()).registerCalculator(captor.capture());
            @SuppressWarnings("unchecked") ContextCalculator<Object> calculator = captor.getValue();
            var werte = new ArrayList<String>();
            calculator.calculate(player, (key, value) -> werte.add(key + "=" + value));
            assertTrue(werte.contains("punish-muted=false"));
            assertTrue(werte.contains("punish-punished=false"));

            when(mutes.alleFuer(uuid)).thenReturn(List.of(new MuteRecord(uuid, "Steve", "Test", "Mod",
                    System.currentTimeMillis(), System.currentTimeMillis() + 60000L)));
            rechner.signalUpdate();
            werte.clear();
            calculator.calculate(player, (key, value) -> werte.add(key + "=" + value));
            assertTrue(werte.contains("punish-muted=true"));
            assertTrue(werte.contains("punish-punished=true"));
            verify(api.getContextManager()).signalContextUpdate(player);

            rechner.unregister();
            assertFalse(rechner.isRegistered());
            verify(api.getContextManager()).unregisterCalculator(calculator);
        }
    }
}

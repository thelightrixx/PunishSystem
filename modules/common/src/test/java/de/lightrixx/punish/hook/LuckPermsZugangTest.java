package de.lightrixx.punish.hook;

import de.lightrixx.punish.core.OfflineVerzeichnis;
import de.lightrixx.punish.core.SpielerVerzeichnis;
import de.lightrixx.punish.service.ProtectionService;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import org.junit.jupiter.api.Test;

import java.util.OptionalInt;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LuckPermsZugangTest {
    @Test
    void cachedUndOfflineRechteNutzenDenEchtenProviderVertrag() {
        var api = mock(LuckPerms.class, RETURNS_DEEP_STUBS);
        UUID uuid = UUID.randomUUID();
        var user = mock(User.class, RETURNS_DEEP_STUBS);
        when(api.getUserManager().getUser(uuid)).thenReturn(user);
        when(user.getCachedData().getPermissionData().checkPermission("punish.ignore.ban"))
                .thenReturn(net.luckperms.api.util.Tristate.TRUE);
        when(user.getCachedData().getPermissionData().checkPermission("punish.ignore.*"))
                .thenReturn(net.luckperms.api.util.Tristate.FALSE);
        try (var provider = mockStatic(LuckPermsProvider.class)) {
            provider.when(LuckPermsProvider::get).thenReturn(api);
            var zugang = new LuckPermsZugang(() -> true, () -> false);

            assertTrue(zugang.isUserCached(uuid));
            assertTrue(zugang.hasPermissionCachedOnly(uuid, "punish.ignore.ban"));
            assertEquals(LuckPermsZugang.OfflineStatus.GESCHUETZT,
                    zugang.offlineStatusBlocking(uuid, "punish.ignore.ban"));
            assertEquals(java.util.List.of(LuckPermsZugang.OfflineStatus.NICHT_GESCHUETZT,
                            LuckPermsZugang.OfflineStatus.GESCHUETZT),
                    zugang.offlineStatusFuerMehrere(uuid, java.util.List.of("punish.ignore.*", "punish.ignore.ban")));
        }
    }

    @Test
    void gruppengewichteDerEchtenApiSchuetzenHoeherenRang() {
        var api = mock(LuckPerms.class, RETURNS_DEEP_STUBS);
        UUID junior = UUID.randomUUID();
        UUID senior = UUID.randomUUID();
        var juniorUser = mock(User.class);
        var seniorUser = mock(User.class);
        when(api.getUserManager().getUser(junior)).thenReturn(juniorUser);
        when(api.getUserManager().getUser(senior)).thenReturn(seniorUser);
        when(juniorUser.getPrimaryGroup()).thenReturn("junior");
        when(seniorUser.getPrimaryGroup()).thenReturn("senior");
        var juniorGruppe = mock(Group.class);
        var seniorGruppe = mock(Group.class);
        when(api.getGroupManager().getGroup("junior")).thenReturn(juniorGruppe);
        when(api.getGroupManager().getGroup("senior")).thenReturn(seniorGruppe);
        when(juniorGruppe.getWeight()).thenReturn(OptionalInt.of(10));
        when(seniorGruppe.getWeight()).thenReturn(OptionalInt.of(100));
        try (var provider = mockStatic(LuckPermsProvider.class)) {
            provider.when(LuckPermsProvider::get).thenReturn(api);
            var zugang = new LuckPermsZugang(() -> true, () -> false);
            var schutz = new ProtectionService(mock(SpielerVerzeichnis.class), mock(OfflineVerzeichnis.class), zugang);

            assertEquals(OptionalInt.of(100), zugang.rangGewicht(senior));
            assertTrue(schutz.istRanghoeher(junior, senior));
            assertFalse(schutz.istRanghoeher(senior, junior));
        }
    }

    @Test
    void fehlendeCachedDataIstKeineRechteentscheidung() {
        var api = mock(LuckPerms.class, RETURNS_DEEP_STUBS);
        var uuid = UUID.randomUUID();
        var user = mock(User.class);
        when(api.getUserManager().getUser(uuid)).thenReturn(user);
        try (var provider = mockStatic(LuckPermsProvider.class)) {
            provider.when(LuckPermsProvider::get).thenReturn(api);
            var zugang = new LuckPermsZugang(() -> true, () -> false);
            var schutz = LuckPermsZugang.OfflineStatus.UNBEKANNT;
            assertEquals(schutz, zugang.offlineStatusCachedOnly(uuid, "punish.ignore.ban"));
            assertEquals(java.util.List.of(schutz, schutz),
                    zugang.offlineStatusFuerMehrere(uuid, java.util.List.of("punish.ignore.*", "punish.ignore.ban")));
        }
    }

    @Test
    void unterbrechungBeimLadenBleibtErhalten() {
        var api = mock(LuckPerms.class, RETURNS_DEEP_STUBS);
        var uuid = UUID.randomUUID();
        when(api.getUserManager().getUser(uuid)).thenReturn(null);
        when(api.getUserManager().loadUser(uuid)).thenReturn(new java.util.concurrent.CompletableFuture<>());
        try (var provider = mockStatic(LuckPermsProvider.class)) {
            provider.when(LuckPermsProvider::get).thenReturn(api);
            var zugang = new LuckPermsZugang(() -> true, () -> false);
            boolean unterbrochen;
            Thread.currentThread().interrupt();
            try {
                assertEquals(LuckPermsZugang.OfflineStatus.UNBEKANNT,
                        zugang.offlineStatusBlocking(uuid, "punish.ignore.ban"));
            } finally {
                unterbrochen = Thread.interrupted();
            }
            assertTrue(unterbrochen, "Der Interrupt-Status muss beim Laden erhalten bleiben");
        }
    }
}

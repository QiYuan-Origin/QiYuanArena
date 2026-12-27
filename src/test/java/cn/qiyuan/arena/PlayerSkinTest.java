package cn.qiyuan.arena;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.mojang.authlib.SignatureState;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.mojang.authlib.minecraft.MinecraftProfileTextures;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerSkinTest {
    @Test void identityUsesTheAccountIdWhenKnownAndCaseInsensitiveNamesOtherwise() {
        UUID alex = UUID.randomUUID();
        var account = new PlayerSkin(alex, "Alex");
        assertEquals(alex.toString(), account.key());
        assertTrue(account.matches(alex, "Sky"));
        assertFalse(account.matches(UUID.randomUUID(), "Alex"));
        var lookup = new PlayerSkin(null, "Alex");
        assertEquals(new PlayerSkin(null, "aLEX").key(), lookup.key());
        assertTrue(lookup.matches(alex, "ALEX"));
        assertFalse(lookup.matches(alex, "Sky"));
    }

    @Test void onlyVerifiedProfilesWithAnActualSkinCanSupplyANicknameTexture() {
        var property = new ProfileProperty("textures", "sample", "signature");
        var skin = new MinecraftProfileTexture("sample-skin", Map.of());
        assertTrue(PlayerSkin.usable(property, p ->
                new MinecraftProfileTextures(skin, null, null, SignatureState.SIGNED)));
        assertFalse(PlayerSkin.usable(property, p ->
                new MinecraftProfileTextures(null, skin, null, SignatureState.SIGNED)));
        assertFalse(PlayerSkin.usable(property, p ->
                new MinecraftProfileTextures(skin, null, null, SignatureState.INVALID)));
        assertFalse(PlayerSkin.usable(property, p -> { throw new IllegalArgumentException(); }));
        var unsigned = new ProfileProperty("textures", "menu-icon");
        assertFalse(PlayerSkin.usable(unsigned, p -> fail("Unsigned metadata must not be unpacked")));
    }

    @Test void replacingAMenuIconDoesNotRenewOrReplaceTheLastVerifiedTexture() {
        var signed = new ProfileProperty("textures", "sample", "signature");
        var icon = new ProfileProperty("textures", "menu-icon");
        var first = ArenaPlayerHeads.CachedSkin.merge(null, signed, true, 0);
        var changed = ArenaPlayerHeads.CachedSkin.merge(first, icon, false, 1);
        assertSame(icon, changed.menu());
        assertSame(signed, changed.signed());
        assertEquals(first.keepUntil(), changed.keepUntil());
        var stale = ArenaPlayerHeads.CachedSkin.merge(changed, null, false, first.keepUntil());
        assertNull(stale.menu());
        assertNull(stale.signed());
    }
}

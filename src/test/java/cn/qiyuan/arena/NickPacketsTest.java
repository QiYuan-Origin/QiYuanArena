package cn.qiyuan.arena;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.google.common.collect.ArrayListMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NickPacketsTest {
    private static GameProfile account() {
        var properties = ArrayListMultimap.<String, Property>create();
        properties.put("textures", new Property("textures", "own", "original"));
        properties.put("other", new Property("other", "preserve"));
        return new GameProfile(UUID.randomUUID(), "Real", new PropertyMap(properties));
    }

    @Test void replacesTheWireTextureAndNameWithoutTouchingLoginData() {
        var login = account();
        var appearance = NickPackets.Appearance.copy(login, "Mask", new ProfileProperty("textures", "skin", "signed"));
        assertEquals(login.id(), appearance.id());
        assertEquals("Mask", appearance.name());
        assertEquals(2, appearance.properties().size());
        assertTrue(appearance.properties().containsEntry("textures", new Property("textures", "skin", "signed")));
        assertTrue(appearance.properties().containsEntry("other", new Property("other", "preserve")));
        assertEquals("Real", login.name());
        assertTrue(login.properties().containsEntry("textures", new Property("textures", "own", "original")));
        assertSame(login, NickPackets.Appearance.copy(login, null, new ProfileProperty("textures", "skin", "signed")));
    }

    @Test void missingOrUnsignedSkinCannotEraseOriginalTexture() {
        var login = account();
        assertSame(login.properties(), NickPackets.Appearance.copy(login, "Mask", null).properties());
        assertSame(login.properties(), NickPackets.Appearance.copy(login, "Mask",
                new ProfileProperty("textures", "no-signature")).properties());
        assertSame(login.properties(), NickPackets.Appearance.copy(login, "Mask",
                new ProfileProperty("other", "value", "signed")).properties());
    }

    @Test void wireRenamesMoveTheExactCurrentEntryAndLeaveOtherViewersAlone() {
        var first = new NickPackets.Teams();
        var second = new NickPackets.Teams();
        assertEquals("Real", first.join("red", "Real", "Real"));
        assertEquals("Mask", second.join("blue", "Real", "Mask"));
        assertEquals(new NickPackets.Teams.Member("red", "Real"), first.rename("Real", "Mask"));
        assertNull(first.rename("Real", "Mask"));
        assertEquals("Mask", first.join("qa12", "Real", "Updated"));
        first.remove("red");
        assertEquals(new NickPackets.Teams.Member("qa12", "Mask"), first.rename("Real", "Updated"));
        assertEquals("Updated", first.leave("qa12", "Real", "Real"));
        assertNull(first.rename("Real", "Real"));
        assertEquals(new NickPackets.Teams.Member("blue", "Mask"), second.rename("Real", "Real"));
        second.remove("blue");
        assertNull(second.rename("Real", "Other"));
    }
}

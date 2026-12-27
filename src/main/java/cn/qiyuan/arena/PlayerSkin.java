package cn.qiyuan.arena;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.mojang.authlib.SignatureState;
import com.mojang.authlib.minecraft.MinecraftProfileTextures;
import com.mojang.authlib.properties.Property;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

/** Resolve an account by UUID, or by name when the account is not cached locally. */
record PlayerSkin(UUID id, String name) {
    record Result(ProfileProperty property, boolean pending) {}

    String key() {
        return id == null ? "name:" + name.toLowerCase(Locale.ROOT) : id.toString();
    }

    boolean matches(UUID resolvedId, String resolvedName) {
        return id == null ? name.equalsIgnoreCase(resolvedName) : id.equals(resolvedId);
    }

    static boolean usable(ProfileProperty property, Function<Property, MinecraftProfileTextures> unpack) {
        if (property == null || !"textures".equals(property.getName()) || !property.isSigned()) return false;
        String data = property.getValue();
        String signature = property.getSignature();
        if (data.isBlank() || signature == null || signature.isBlank()) return false;
        try {
            var textures = unpack.apply(new Property("textures", data, signature));
            // A valid, signed profile can contain a cape without a player skin.
            return textures != null && textures.signatureState() == SignatureState.SIGNED
                    && textures.skin() != null && !textures.skin().getUrl().isBlank();
        } catch (RuntimeException malformed) {
            return false;
        }
    }
}

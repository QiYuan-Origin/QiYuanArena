package cn.qiyuan.arena;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.object.SpriteObjectContents;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RogueDraftDialogTest {
    private static RogueCards.Card card(String id, Material material) {
        return new RogueCards.Card(id, material, "&b武器强化 &8· &f铁斧", List.of("&7石斧 &8→ &a铁斧", "", "&e点击选择"));
    }

    @Test void firstValidOwnerClickConsumesAllButtonsIncludingExit() {
        var owner = new Object();
        var calls = new ArrayList<Integer>();
        var pending = new RogueDraftDialog.Pending(owner, 3, calls::add, () -> calls.add(-1));
        pending.claim(new Object(), 0);
        pending.claim(owner, 3);
        pending.claim(owner, -2);
        assertTrue(calls.isEmpty());
        pending.claim(owner, 2);
        pending.claim(owner, 1);
        pending.claim(owner, -1);
        assertEquals(List.of(2), calls);
    }

    @Test void escapeAndTimeoutRetireTheOldCallbacksWithoutPicking() {
        var owner = new Object();
        var reopened = new AtomicInteger();
        var escaped = new RogueDraftDialog.Pending(owner, 3, i -> fail(), reopened::incrementAndGet);
        escaped.claim(owner, -1);
        escaped.claim(owner, -1);
        escaped.claim(owner, 2);
        var expired = new RogueDraftDialog.Pending(owner, 1, i -> fail(), reopened::incrementAndGet);
        expired.cancel();
        expired.claim(owner, 0);
        expired.claim(owner, -1);
        assertEquals(1, reopened.get());
    }

    @Test void cardButtonContainsThePanelAndIconWithoutChangingTheTextFont() {
        var text = new Text(null);
        var card = card("weapon-axe", Material.IRON_AXE);
        var name = text.parse(card.name());
        var label = RogueDraftDialog.label(card, name, true, 80);
        var panel = assertInstanceOf(TextComponent.class, label.children().getFirst());
        assertTrue(panel.content().startsWith("\ue4f0\ue4f1"));
        assertEquals(Key.key("arena:rogue"), panel.style().font());
        var content = label.children().get(1);
        assertEquals(RogueDraftDialog.icon(card, true), content.children().getFirst());
        assertEquals(name, content.children().getLast());
        assertNull(content.style().font());
        assertEquals(content, RogueDraftDialog.label(card, name, true, 260));
        assertEquals("武器强化 · 铁斧\n石斧 → 铁斧\n\n点击选择",
                PlainTextComponentSerializer.plainText().serialize(RogueDraftDialog.tooltip(text, card)));
    }

    @Test void noPackUsesNativeSpritesOnTheButtonWithNoPrivateGlyphs() {
        for (var material : List.of(Material.IRON_AXE, Material.SHIELD, Material.TARGET, Material.WIND_CHARGE)) {
            var card = card("example", material);
            var name = new Text(null).parse(card.name());
            var label = RogueDraftDialog.label(card, name, false, 0);
            var icon = assertInstanceOf(ObjectComponent.class, label.children().getFirst());
            var sprite = assertInstanceOf(SpriteObjectContents.class, icon.contents());
            String expected = switch (material) {
                case SHIELD -> "gui/container/slot/shield";
                case TARGET -> "blocks/block/target_side";
                case WIND_CHARGE -> "items/item/wind_charge";
                default -> "items/item/iron_axe";
            };
            assertEquals(expected, sprite.atlas().value() + "/" + sprite.sprite().value());
            assertEquals(name, label.children().getLast());
            assertNull(label.style().font());
        }
    }

    @Test void stockCardsMapToDistinctPackedIconsAndPotionColors() throws Exception {
        var rules = ConfigTest.resource("rogue.yml");
        var icons = new HashSet<Material>();
        for (String gear : Objects.requireNonNull(rules.getConfigurationSection("gear")).getKeys(false)) {
            for (String item : rules.getStringList("gear." + gear + ".tiers")) icons.add(Material.valueOf(item));
        }
        for (String ability : Objects.requireNonNull(rules.getConfigurationSection("abilities")).getKeys(false)) {
            icons.add(Material.valueOf(rules.getString("abilities." + ability + ".icon", "ENCHANTED_BOOK")));
        }
        icons.addAll(List.of(Material.ENCHANTED_BOOK, Material.POTION, Material.SPLASH_POTION,
                Material.GOLDEN_APPLE, Material.ENDER_PEARL, Material.WIND_CHARGE, Material.ARROW,
                Material.TOTEM_OF_UNDYING));
        var seen = new HashSet<Component>();
        for (var icon : icons) {
            var value = RogueDraftDialog.icon(card("example", icon), true);
            assertEquals(Key.key("arena:rogue"), value.style().font(), icon.name());
            assertTrue(seen.add(value), icon.name());
        }
        var colors = new HashSet<>();
        for (String id : List.of("healing", "poison", "slowness", "weakness", "swiftness", "regeneration", "fireproof")) {
            var icon = RogueDraftDialog.icon(card(id, Material.POTION), true);
            assertTrue(colors.add(icon.color()));
            assertEquals(2, icon.children().size(), id);
        }
    }

    @Test void onlyPacksWithTheButtonFontOptInToItsGlyphs() throws Exception {
        var card = card("weapon-axe", Material.STONE_AXE);
        var name = new Text(null).parse(card.name());
        var button = assertInstanceOf(TranslatableComponent.class, RogueDraftDialog.button(card, name, 80));
        String lang = "assets/arena/lang/en_us.json";
        var language = JsonParser.parseString(resource("hud-pack/" + lang)).getAsJsonObject();
        assertEquals(1, resource("hud-pack-files.txt").lines().filter(lang::equals).count());
        assertEquals("%1$s", language.get(button.key()).getAsString());
        assertEquals("%2$s", button.fallback());
        assertEquals(RogueDraftDialog.label(card, name, true, 80), button.arguments().getFirst().value());
        assertEquals(RogueDraftDialog.label(card, name, false, 80), button.arguments().getLast().value());
    }

    @Test void publisherManifestIncludesButtonFontAndItsOnlyArenaBitmap() throws Exception {
        String manifest = resource("hud-pack-files.txt");
        String font = "assets/arena/font/rogue.json";
        String panel = "assets/arena/textures/font/hud/sidebar_row.png";
        for (String path : List.of(font, panel)) assertEquals(1, manifest.lines().filter(path::equals).count());
        var glyphs = new HashSet<String>();
        var providers = JsonParser.parseString(resource("hud-pack/" + font)).getAsJsonObject().getAsJsonArray("providers");
        for (var provider : providers) {
            var bitmap = provider.getAsJsonObject();
            if (!bitmap.has("file")) continue;
            assertTrue(glyphs.add(bitmap.getAsJsonArray("chars").get(0).getAsString()));
            assertEquals(16, bitmap.get("height").getAsInt());
            assertEquals(12, bitmap.get("ascent").getAsInt());
            String file = bitmap.get("file").getAsString();
            if (!file.startsWith("minecraft:")) assertEquals("arena:font/hud/sidebar_row.png", file);
        }
        var advances = providers.get(providers.size() - 1).getAsJsonObject().getAsJsonObject("advances");
        try (var in = Objects.requireNonNull(getClass().getResourceAsStream("/hud-pack/" + panel))) {
            var image = ImageIO.read(in);
            assertEquals(0, Math.round(image.getWidth() * 16f / image.getHeight()) + 1 + advances.get("\ue4f1").getAsInt());
        }
    }

    private static String resource(String path) throws IOException {
        try (var in = Objects.requireNonNull(RogueDraftDialogTest.class.getResourceAsStream("/" + path))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}

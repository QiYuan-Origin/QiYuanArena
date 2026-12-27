package cn.qiyuan.arena;

import io.papermc.paper.dialog.DialogResponseView;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FreeKitDialogTest {
    private record Response(Map<String, Object> fields) implements DialogResponseView {
        @Override public BinaryTagHolder payload() { throw new AssertionError("Unexpected raw payload read"); }
        @Override public String getText(String key) { return fields.get(key) instanceof String text ? text : null; }
        @Override public Boolean getBoolean(String key) { return fields.get(key) instanceof Boolean value ? value : null; }
        @Override public Float getFloat(String key) { return fields.get(key) instanceof Float value ? value : null; }
    }

    @Test void levelsOnlyAcceptOptionsThatTheDialogOffered() {
        var capped = new FreeKitDialog.LevelOptions(1, 3, 5);
        assertEquals(List.of(0, 1, 2, 3, 5), capped.values());
        assertEquals(5, FreeKitDialog.level(new Response(Map.of("e0", "5")), "e0", capped));
        assertEquals(0, FreeKitDialog.level(new Response(Map.of("e0", "0")), "e0", capped));
        assertEquals(-1, FreeKitDialog.level(new Response(Map.of("e0", "4")), "e0", capped));
        assertEquals(-1, FreeKitDialog.level(new Response(Map.of()), "e0", capped));
        assertEquals(List.of(0, 7), new FreeKitDialog.LevelOptions(1, 0, 7).values());
    }

    @Test void singleLevelFieldsPreserveBooleanTyping() {
        var single = new FreeKitDialog.LevelOptions(1, 1, 1);
        assertTrue(single.toggle());
        assertFalse(new FreeKitDialog.LevelOptions(1, 1, 3).toggle());
        assertEquals(1, FreeKitDialog.level(new Response(Map.of("e0", true)), "e0", single));
        assertEquals(0, FreeKitDialog.level(new Response(Map.of("e0", false)), "e0", single));
        assertEquals(-1, FreeKitDialog.level(new Response(Map.of("e0", "true")), "e0", single));
    }

    @Test void reloadReplacesOnlyTheFormerDefaultButtonLore() throws Exception {
        var defaults = ConfigTest.resource("menus/main.yml");
        var owner = new YamlConfiguration();
        owner.set("buttons.enchant.lore", List.of("&7只显示这件物品支持的附魔", "&e点击进入，左右键调整等级"));
        FilesConfig.merge(owner, defaults);
        assertEquals(List.of("&e点击打开附魔对话框"), owner.getStringList("buttons.enchant.lore"));
        assertEquals("&d编辑附魔", owner.getString("enchantment-dialog.title"));
        owner.set("buttons.enchant.lore", List.of("服务器自定义说明"));
        FilesConfig.merge(owner, defaults);
        assertEquals(List.of("服务器自定义说明"), owner.getStringList("buttons.enchant.lore"));
        assertFalse(ConfigTest.resource("menus/studio.yml").contains("pages.enchant"));
    }
}

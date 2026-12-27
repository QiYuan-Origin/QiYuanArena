package cn.qiyuan.arena;

import net.kyori.adventure.key.Key;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HotbarTest {
    @Test void partyMenuIsVisibleToAllMembersEvenAtCapacity() {
        for(boolean captain:new boolean[]{false,true})for(int members:new int[]{1,2,8}){
            assertTrue(Hotbar.partyActionVisible("invite",captain,members,false));
            assertTrue(Hotbar.partyActionVisible("back",captain,members,false));
            assertEquals(captain,Hotbar.partyActionVisible("pvp",captain,members,true));
            assertEquals(captain,Hotbar.partyActionVisible("monsters",captain,members,true));
            assertFalse(Hotbar.partyActionVisible("monsters",captain,members,false));
        }
    }

    @Test void legacyPartyButtonOpensMenuWithoutLosingOwnerPositions() throws Exception {
        var defaults=ConfigTest.resource("hotbar.yml");
        var old=new org.bukkit.configuration.file.YamlConfiguration();
        old.set("config_version",4);
        old.set("party.invite.slot",6);
        old.set("party.invite.material","WRITABLE_BOOK");
        old.set("party.invite.name","&a邀请队友");
        old.set("party.invite.lore",java.util.List.of("&7右键选择在线玩家"));
        old.set("party.invite.sound","owner-sound");
        FilesConfig.merge(old,defaults);
        assertEquals(6,old.getInt("party.invite.slot"));
        assertEquals("ALLAY_SPAWN_EGG",old.getString("party.invite.material"));
        assertEquals("&b队伍主菜单",old.getString("party.invite.name"));
        assertEquals(defaults.getStringList("party.invite.lore"),old.getStringList("party.invite.lore"));
        assertEquals("owner-sound",old.getString("party.invite.sound"));
    }

    @Test void freeKitTrashUsesUndoableSelectionAndHasAnEmptyState() throws Exception {
        var defaults=ConfigTest.resource("menus/free-kit.yml");
        var old=new org.bukkit.configuration.file.YamlConfiguration();
        old.set("config_version",2);
        old.set("buttons.clear.material","RED_DYE");
        old.set("buttons.clear.name","&c清空此格");
        old.set("buttons.clear.lore",java.util.List.of("自定义移除说明"));
        FilesConfig.merge(old,defaults);
        assertEquals("LAVA_BUCKET",old.getString("buttons.clear.material"));
        assertEquals("&c垃圾桶",old.getString("buttons.clear.name"));
        assertEquals(java.util.List.of("自定义移除说明"),old.getStringList("buttons.clear.lore"));
        assertTrue(old.getStringList("buttons.clear-empty.lore").getFirst().contains("{slot}"));
        assertTrue(defaults.getStringList("buttons.clear.lore").stream().anyMatch(line->line.contains("撤销")));
    }
    @Test void onlyWearableModelsInTheirPhysicalArmorSlotsBecomeRealItems() {
        Key boots=Key.key("minecraft:leather_boots");
        assertEquals(Material.LEATHER_BOOTS,Hotbar.wornMaterial(36,boots));
        assertEquals(Material.IRON_LEGGINGS,Hotbar.wornMaterial(37,Key.key("iron_leggings")));
        assertEquals(Material.CHAINMAIL_CHESTPLATE,Hotbar.wornMaterial(38,Key.key("chainmail_chestplate")));
        assertEquals(Material.ELYTRA,Hotbar.wornMaterial(38,Key.key("elytra")));
        assertEquals(Material.TURTLE_HELMET,Hotbar.wornMaterial(39,Key.key("turtle_helmet")));
        for(int n=0;n<=40;n++)if(n!=36)assertEquals(Material.PAPER,Hotbar.wornMaterial(n,boots));
        assertEquals(Material.PAPER,Hotbar.wornMaterial(36,Key.key("custom:leather_boots")));
        assertEquals(Material.PAPER,Hotbar.wornMaterial(36,Key.key("compass")));
        assertEquals(Material.PAPER,Hotbar.wornMaterial(36,null));
    }

    @Test void studioLobbyDoesNotWearOrShowTheRemovedBootButton() throws Exception {
        var page=ConfigTest.resource("menus/studio.yml").getConfigurationSection("pages.hotbar-lobby");
        assertFalse(page.isConfigurationSection("slots.40"));
        assertEquals(Material.PAPER,Hotbar.wornMaterial(36,null));
    }
}

package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class FixedModeLoadoutTest {
    private static Map<Integer,KitItems.Spec> read(YamlConfiguration source,String key) {
        var items=new HashMap<Integer,KitItems.Spec>();
        for(var row:source.getMapList("mode-kits."+key+".items")){
            assertTrue(row.containsKey("slot"));
            var spec=KitItems.parse(row,0);
            assertNull(items.put(spec.slot(),spec),key+" / "+spec.slot());
        }
        return items;
    }

    @Test void pitHasAllFortyOneSlotsAndOnlyRequestedEnchantments() throws Exception {
        var items=read(ConfigTest.resource("kits.yml"),Loadouts.PIT);
        var materials=List.of(
                "DIAMOND_SWORD","DIAMOND_AXE","DIAMOND_PICKAXE","LEVER","OAK_TRAPDOOR","GOLDEN_APPLE","WATER_BUCKET","COBBLESTONE","COBWEB",
                "COBBLESTONE_SLAB","ARROW","STONE_BUTTON","WATER_BUCKET","WATER_BUCKET","WATER_BUCKET","OAK_PLANKS","SHIELD","LAVA_BUCKET",
                "OAK_SHELF","BOW","CHEST","LAVA_BUCKET","WHITE_BED","LAVA_BUCKET","OAK_BUTTON","ARMOR_STAND","LAVA_BUCKET",
                "OAK_SIGN","LADDER","OAK_FENCE_GATE","POINTED_DRIPSTONE","WHITE_BED","COBBLESTONE_WALL","OAK_DOOR","OAK_PRESSURE_PLATE","COBWEB",
                "DIAMOND_BOOTS","DIAMOND_LEGGINGS","DIAMOND_CHESTPLATE","DIAMOND_HELMET","SHIELD");
        assertEquals(41,items.size());
        for(int i=0;i<41;i++){
            var item=items.get(i);
            assertNotNull(item,"slot "+i);
            assertEquals(materials.get(i),item.material().name(),"slot "+i);
            int amount=switch(i){
                case 3,4,7,8,9,11,15,18,20,24,28,29,30,32,33,34,35 -> 64;
                case 5,10 -> 32;
                case 25,27 -> 16;
                default -> 1;
            };
            assertEquals(amount,item.amount(),"slot "+i);
            Map<NamespacedKey,Integer> enchantments=switch(i){
                case 0 -> Map.of(NamespacedKey.minecraft("sharpness"),3);
                case 1,2 -> Map.of(NamespacedKey.minecraft("efficiency"),1);
                case 19 -> Map.of(NamespacedKey.minecraft("power"),1);
                case 36,37,38,39 -> Map.of(NamespacedKey.minecraft("protection"),2,NamespacedKey.minecraft("unbreaking"),1);
                default -> Map.of();
            };
            assertEquals(enchantments,item.enchantments(),"slot "+i);
        }
    }

    @Test void draftIsReadOnlyAndCannotUseOldStudioOrPersonalLayouts() throws Exception {
        var items=read(ConfigTest.resource("kits.yml"),Loadouts.ROGUE);
        assertEquals(Set.of(0),items.keySet());
        assertEquals(Material.WOODEN_AXE,items.get(0).material());
        assertEquals(1,items.get(0).amount());
        assertTrue(items.get(0).enchantments().isEmpty());
        var menu=ConfigTest.resource("menus/layouts.yml");
        var studio=ConfigTest.resource("menus/studio.yml");
        var page=new Menus.Page(UUID.randomUUID(),"layout-choose");
        var slots=Loadouts.selectorSlots(page,menu,Studio.pageStyle(studio,page.studioId,0,54));
        assertFalse(slots.containsKey(Loadouts.ROGUE));
        assertTrue(slots.containsKey(Loadouts.PIT));
        var override=new YamlConfiguration();
        override.set("size",41);
        assertThrows(IllegalArgumentException.class,()->StudioKits.validate("kit-rogue-draft",override));
        var raw=new ItemStack[41];
        assertSame(raw,StudioKits.apply(null,studio,Loadouts.ROGUE,raw));
        assertFalse(menu.getString("texts.draft-locked","").isBlank());
    }

    @Test void ownerKitRecordsAndCustomChoicesSurviveOldAndCurrentVersionMigrations() throws Exception {
        var shipped=ConfigTest.resource("kits.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",14);
        var ownerItems=List.of(Map.of("slot",0,"material","IRON_PICKAXE"));
        owner.set("kits.kakeng.items",ownerItems);
        owner.set("admin-overrides.kakeng.5","empty");
        FilesConfig.mergeCatalog(owner,shipped,"kits");
        for(String key:List.of(Loadouts.PIT,Loadouts.ROGUE)){
            assertEquals(read(shipped,key),read(owner,key));
            assertFalse(shipped.contains("kits."+key));
        }
        assertEquals(ownerItems,owner.getMapList("kits.kakeng.items"));
        assertEquals("empty",owner.getString("admin-overrides.kakeng.5"));
        owner.set("mode-kits.kakeng.items",ownerItems);
        owner.set("mode-kits.rogue-draft",null);
        FilesConfig.mergeCatalog(owner,shipped,"kits");
        assertEquals(ownerItems,owner.getMapList("mode-kits.kakeng.items"));
        assertEquals(read(shipped,Loadouts.ROGUE),read(owner,Loadouts.ROGUE));
    }

    @Test void builtInMatchesIgnoreOldMapSelectionsAndWinOverrides() {
        for(String key:List.of(Loadouts.PIT,Loadouts.ROGUE)){
            var owner=new YamlConfiguration();
            owner.set("admin-rounds-to-win."+key,42);
            for(String side:List.of("solo","duo")){
                owner.set("admin-map-type."+key+"."+side,"MACE");
                owner.set("admin-disabled-maps."+key+"."+side,List.of("r06"));
            }
            var before=owner.saveToString();
            var edit=new AdminKitDraft(new ItemStack[41]);
            edit.loadMatchSettings(new YamlConfiguration(),owner,key);
            edit.adjustWins(true,false);
            edit.adjustWins(false,true);
            assertEquals(key.equals(Loadouts.PIT)?1:9,edit.wins);
            assertEquals(AdminKitDraft.Pool.DEFAULT,edit.soloPool);
            assertEquals(AdminKitDraft.Pool.DEFAULT,edit.duoPool);
            assertTrue(edit.disabledSoloMaps.isEmpty());
            assertTrue(edit.disabledDuoMaps.isEmpty());
            edit.saveMatchSettings(owner);
            assertEquals(before,owner.saveToString());
        }
    }

    @Test void categoryIsNotAQueueAndBothKitsAreListedForDuels() throws Exception {
        var messages=ConfigTest.resource("messages.yml");
        assertTrue(Menus.reservedKit("rogue"));
        assertFalse(Menus.selectableAdminKit("rogue"));
        assertFalse(Loadouts.known("rogue"));
        assertFalse(Loadouts.playableKey("rogue",List.of()));
        assertTrue(Menus.nativeFooter("rogue-loadouts",49));
        for(String key:List.of(Loadouts.PIT,Loadouts.ROGUE)){
            assertTrue(Loadouts.known(key));
            assertTrue(Loadouts.playableKey(key,List.of()));
            assertTrue(Menus.reservedKit(key));
            assertTrue(MatchFlow.supports(1,key));
            assertFalse(MatchFlow.supports(4,key));
            assertEquals("arena.duel."+key,MatchFlow.permission(key));
            for(String file:List.of("plugin.yml","paper-plugin.yml"))
                assertTrue(ConfigTest.resource(file).getBoolean("permissions.arena.duel."+key+".default"));
            assertTrue(messages.getString("help-duels."+key,"").contains("/quick "+key));
        }
        for(String model:List.of("diamond_pickaxe","wooden_axe","enchanted_book"))
            assertTrue(QueueSprites.supported(Key.key(model)));
        assertTrue(messages.getString("duel-rogue-pool","").contains("{pool}"));
        assertTrue(messages.getString("duel-pit-size","").contains("{size}"));
    }
}

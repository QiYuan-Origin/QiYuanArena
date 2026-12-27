package cn.qiyuan.arena;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class BedWarsLoadoutTest {
    private static Map<Integer,KitItems.Spec> read(YamlConfiguration kits,String key){
        var slots=new HashMap<Integer,KitItems.Spec>();
        for(var row:kits.getMapList((BedWars.modern(key)?"bedwars-kits.":"legacy-kits.")+key+".items")){
            var item=KitItems.parse(row,0);
            assertNull(slots.put(item.slot(),item));
        }
        return slots;
    }

    @Test void toolAndArmorSlotsMatchAndOnlyItemsVariantHasConsumables()throws Exception{
        var kits=ConfigTest.resource("kits.yml");
        var ordinary=read(kits,BedWars.KIT);
        var items=read(kits,BedWars.ITEMS);
        assertEquals(9,ordinary.size());
        assertEquals(Material.WOODEN_SWORD,ordinary.get(0).material());
        assertEquals(Material.WHITE_WOOL,ordinary.get(1).material());
        assertEquals(64,ordinary.get(1).amount());
        assertEquals(Material.STONE_PICKAXE,ordinary.get(2).material());
        assertEquals(Material.WOODEN_AXE,ordinary.get(3).material());
        for(int tool:List.of(2,3))
            assertEquals(1,ordinary.get(tool).enchantments().get(NamespacedKey.minecraft("efficiency")));
        assertEquals(Material.SHEARS,ordinary.get(4).material());
        assertEquals(Material.LEATHER_BOOTS,ordinary.get(36).material());
        assertEquals(Material.LEATHER_LEGGINGS,ordinary.get(37).material());
        assertEquals(Material.LEATHER_CHESTPLATE,ordinary.get(38).material());
        assertEquals(Material.LEATHER_HELMET,ordinary.get(39).material());
        assertEquals(Material.FIRE_CHARGE,items.get(5).material());
        assertEquals(2,items.remove(5).amount());
        assertEquals(Material.TNT,items.get(6).material());
        assertEquals(1,items.remove(6).amount());
        assertEquals(Material.GOLDEN_APPLE,items.get(7).material());
        assertEquals(2,items.remove(7).amount());
        assertEquals(ordinary,items);
    }

    @Test void migrationPreservesOwnerEditsAndRepairsMissingVariantsEvenAtCurrentVersion()throws Exception{
        var defaults=ConfigTest.resource("kits.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",12);
        var custom=List.of(Map.of("slot",8,"material","GRAY_WOOL","amount",21));
        owner.set("legacy-kits.bedwars.items",custom);
        owner.set("admin-overrides.bedwars-items.7","empty");
        FilesConfig.mergeCatalog(owner,defaults,"kits");
        assertEquals(custom,owner.getMapList("legacy-kits.bedwars.items"));
        assertEquals(read(defaults,BedWars.ITEMS),read(owner,BedWars.ITEMS));
        assertEquals("empty",owner.getString("admin-overrides.bedwars-items.7"));
        assertEquals("empty",owner.getString("admin-overrides.legacy-bedwars-items.7"));
        assertEquals(custom,owner.getMapList("bedwars-kits.bedwars.items"));
        assertEquals(custom,owner.getMapList("legacy-kits.legacy-bedwars.items"));
        owner.set("bedwars-kits.bedwars",null);
        FilesConfig.mergeCatalog(owner,defaults,"kits");
        assertEquals(read(defaults,BedWars.KIT),read(owner,BedWars.KIT));
        assertEquals(custom,owner.getMapList("legacy-kits.legacy-bedwars.items"));
        assertEquals(read(defaults,BedWars.ITEMS),read(owner,BedWars.LEGACY_ITEMS));
        assertFalse(owner.contains("legacy-kits.legacy-pot"));
    }

    @Test void legacyRulesAndLayoutKeysFollowTheSelectedVariant(){
        var room=new Room("beds",UUID.randomUUID(),false,new YamlConfiguration());
        for(String key:List.of(BedWars.KIT,BedWars.ITEMS,BedWars.LEGACY,BedWars.LEGACY_ITEMS)){
            boolean legacy=LegacyKits.contains(key);
            room.matchKey=key;
            for(int mode:List.of(0,1)){
                room.matchMode=mode;
                assertEquals(legacy,LegacyKits.active(room));
                assertEquals(!legacy,ArenaLobby.choices(mode).contains(key));
                assertEquals(key,Games.issuedLayoutKey(room));
                assertEquals(key,Loadouts.key(key));
                assertEquals(legacy,PvpMenu.visible("legacyBlock",key));
                assertEquals(!legacy,PvpMenu.visible("kb",key));
            }
            room.matchMode=2;
            assertFalse(LegacyKits.active(room));
            assertFalse(ArenaLobby.choices(2).contains(key));
        }
    }

    @Test void recoloringFollowsActualMaterialsAndResupplyNeverMutatesTheRoundTemplate()throws Exception{
        var template=new ItemStack[41];
        read(ConfigTest.resource("kits.yml"),BedWars.ITEMS)
                .forEach((slot,spec)->template[slot]=new Stack(spec.material(),spec.amount()));
        template[22]=template[1];
        template[1]=new Stack(Material.GRAY_WOOL,7);
        template[12]=template[39];
        template[39]=null;
        for(int team:List.of(0,1,0)){
            var issued=Games.cloneItems(template);
            Loadouts.bedWarsColors(issued,team);
            for(int slot:List.of(22,1)){
                assertEquals(team==0?Material.RED_WOOL:Material.BLUE_WOOL,issued[slot].getType());
                assertEquals(template[slot].getAmount(),issued[slot].getAmount());
            }
            for(int slot:List.of(12,36,37,38)){
                assertEquals(Room.waypointColor(team),((Stack)issued[slot]).color);
                assertNull(((Stack)template[slot]).color);
            }
            assertNull(issued[39]);
            assertEquals(Material.FIRE_CHARGE,issued[5].getType());
            assertEquals(2,issued[5].getAmount());
            issued[5]=null;
            assertEquals(Material.WHITE_WOOL,template[22].getType());
            assertEquals(Material.GRAY_WOOL,template[1].getType());
        }
        assertThrows(IllegalArgumentException.class,()->Loadouts.bedWarsColors(template,-1));
    }

    private static final class Stack extends ItemStack {
        private final Material material;
        private final int amount;
        private Color color;
        Stack(Material material,int amount){this.material=material;this.amount=amount;}
        @Override public boolean isEmpty(){return false;}
        @Override public Material getType(){return material;}
        @Override public int getAmount(){return amount;}
        @Override public Stack clone(){return withType(material);}
        @Override public Stack withType(Material type){
            var copy=new Stack(type,amount);
            copy.color=color;
            return copy;
        }
        @Override public <M extends ItemMeta> boolean editMeta(Class<M> type,Consumer<? super M> edit){
            assertEquals(LeatherArmorMeta.class,type);
            edit.accept(type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},
                    (proxy,method,args)->{
                        assertEquals("setColor",method.getName());
                        color=(Color)args[0];
                        return null;
                    })));
            return true;
        }
    }
}

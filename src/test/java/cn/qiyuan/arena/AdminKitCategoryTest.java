package cn.qiyuan.arena;

import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AdminKitCategoryTest {
    @Test void categoryButtonsAndTitlesAreBundled()throws Exception{
        var menus=ConfigTest.resource("menus/main.yml");
        assertTrue(menus.getString("titles.admin-kit-categories","").contains("分类"));
        assertTrue(menus.getString("titles.admin-kits","").contains("普通"));
        assertTrue(menus.getString("titles.admin-kits-special","").contains("特殊"));
        for(String key:List.of("admin-kit-standard","admin-kit-special")){
            assertNotNull(menus.getString("buttons."+key+".name"),key);
            assertFalse(menus.getStringList("buttons."+key+".lore").isEmpty(),key);
        }
    }

    @Test void specialFamiliesAreGroupedAndRetiredTeamIsHidden()throws Exception{
        var keys=Menus.editableKits(List.of("owner-kit","team","flash-hunter-tank","flash-mace"));

        var special=List.of("flash","legacy","rogue-draft","flash-hunter-normal","flash-hunter-tank","flash-hunter-mace",
                "flash-hunter-explosive","flash-prey-mace","flash-prey-runner","legacy-uhc","legacy-pot",
                BedWars.LEGACY,BedWars.LEGACY_ITEMS);
        assertEquals(special,Menus.adminKitCategory(keys,true));
        for(String key:special)assertTrue(Menus.reservedKit(key),key);
        var ordinary=Menus.adminKitCategory(keys,false);
        assertTrue(ordinary.containsAll(List.of("vanilla","sword","axe","mace","spearmace","cart","owner-kit","kakeng")));
        assertTrue(java.util.Collections.disjoint(ordinary,special));
        assertFalse(ordinary.contains("team"));
        assertTrue(Menus.reservedKit("team"));
        assertFalse(Menus.selectableAdminKit("team"));
        assertTrue(ConfigTest.resource("kits.yml").isList("kits.team.items"));
    }

    @Test void specialClassificationDoesNotTreatAliasesOrRetiredFlashKitsAsChoices(){
        var keys=List.of("hop","flash","crystal","hoplite","flash-arsenal","flash-mace","owner-kit");

        assertEquals(List.of("flash"),Menus.adminKitCategory(keys,true));
        assertEquals(List.of("owner-kit"),
                Menus.adminKitCategory(keys,false));
        for(String unavailable:List.of("crystal","hop","hoplite","flash-arsenal","flash-mace"))
            assertFalse(Menus.selectableAdminKit(unavailable),unavailable);
    }

    @Test void ordinaryMatchingExcludesSpecialKitsWithoutChangingMonsterChoicesOrSlots(){
        assertFalse(ArenaLobby.choices(0).contains("flash"));
        assertTrue(ArenaLobby.choices(3).isEmpty());
        assertTrue(ArenaLobby.choices(4).contains("flash"));
        assertFalse(Menus.adminKitCategory(List.of("flash"),false).contains("flash"));
        assertEquals(19,ArenaLobby.soloKitSlot("spearmace"));
        assertEquals(10,ArenaLobby.soloKitSlot("cart"));
    }

    @Test void oldCustomTemplatesCannotRepublishRetiredKits() {
        var old=List.of("hop","hoplite"," HOPLITE ","Hop","hop-variant","hoplite_preset","custom:hop","duo:hoplite");
        var config=new YamlConfiguration();
        config.set("items",List.of("sword"));
        for(String id:old){
            assertTrue(Loadouts.retired(id),id);
            assertTrue(Menus.reservedKit(id),id);
            assertFalse(Menus.selectableAdminKit(id),id);
            assertFalse(Loadouts.registered(id),id);
            assertFalse(Loadouts.playableKey(id,old),id);
            assertFalse(Loadouts.layoutChoice(id),id);
            assertFalse(StudioSync.includeKit(id,true,config),id);
            assertFalse(StudioSync.includeKit(id,false,config),id);
        }
        assertTrue(java.util.Collections.disjoint(Loadouts.choices(old),old));
        assertTrue(java.util.Collections.disjoint(Menus.editableKits(old),old));
        for(int mode=0;mode<=4;mode++)assertTrue(java.util.Collections.disjoint(ArenaLobby.choices(mode),old));
        for(String id:List.of("hopper","shop","hopscotch","owner-kit")){
            assertFalse(Loadouts.retired(id),id);
            assertTrue(Loadouts.playableKey(id,List.of(id)),id);
        }
    }

    @Test void publishedCustomKeysArePlayableAndLegacyTeamIsNot() {
        assertTrue(Loadouts.playableKey("owner-duel-kit", List.of("owner-duel-kit")));
        assertTrue(Loadouts.playableKey("sword", List.of("owner-duel-kit")));
        assertFalse(Loadouts.playableKey("team", List.of("owner-duel-kit")));
        assertFalse(Loadouts.playableKey("unknown-kit", List.of("owner-duel-kit")));
    }

    @Test void oldPagingControlsMigrateWithoutChangingOwnerTextOrOtherButtons()throws Exception{
        for(String resource:List.of("menus/main.yml","menus/free-kit.yml")){
            var defaults=ConfigTest.resource(resource);
            var old=new YamlConfiguration();
            old.set("buttons.previous.material","ARROW");
            old.set("buttons.next.material","BLACK_STAINED_GLASS_PANE");
            old.set("buttons.previous.name","&b自定义上一页");
            old.set("buttons.next.lore",List.of("&7自定义提示"));
            old.set("buttons.return.material","BOOK");
            FilesConfig.merge(old,defaults);
            assertEquals("WHITE_STAINED_GLASS_PANE",defaults.getString("buttons.previous.material"));
            assertEquals("WHITE_STAINED_GLASS_PANE",defaults.getString("buttons.next.material"));
            assertEquals("WHITE_STAINED_GLASS_PANE",old.getString("buttons.previous.material"));
            assertEquals("WHITE_STAINED_GLASS_PANE",old.getString("buttons.next.material"));
            assertEquals("&b自定义上一页",old.getString("buttons.previous.name"));
            assertEquals(List.of("&7自定义提示"),old.getStringList("buttons.next.lore"));
            assertEquals("BOOK",old.getString("buttons.return.material"));
        }
    }
}

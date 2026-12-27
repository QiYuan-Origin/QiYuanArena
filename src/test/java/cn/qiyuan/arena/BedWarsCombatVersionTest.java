package cn.qiyuan.arena;

import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class BedWarsCombatVersionTest {
    private record Variant(String id,boolean legacy,boolean items) {}
    private static final List<Variant> VARIANTS=List.of(
            new Variant("bedwars",false,false),
            new Variant("bedwars-items",false,true),
            new Variant("legacy-bedwars",true,false),
            new Variant("legacy-bedwars-items",true,true));

    @Test void queueAndDuelKeepTheSelectedCombatAcrossDeathAndBedRespawn(){
        var config=new YamlConfiguration();
        var red=UUID.randomUUID();
        var blue=UUID.randomUUID();
        for(var variant:VARIANTS)for(int mode:List.of(0,1)){
            var room=new Room("bed-combat",red,mode==1,config);
            room.matchMode=mode;
            room.matchKey=MatchFlow.key(variant.id());
            room.members.put(red,0);
            room.members.put(blue,1);
            room.pvp=PvpRules.defaults().withCrafting(true).withMining(false).withPlacing(false)
                    .withPlayerDropChance(100).withKb(PvpRules.Kb.preset(PvpRules.KbMode.HIGH));
            MatchFlow.assignMap(room,"bd01",config,new YamlConfiguration());
            assertTrue(BedWars.active(room));
            assertEquals(variant.items(),BedWars.items(room),variant.id());
            assertTrue(room.pvp.mining()&&room.pvp.placing());
            assertFalse(room.pvp.crafting());
            assertEquals(0,room.pvp.playerDropChance());
            assertEquals(PvpRules.KbMode.HIGH,room.pvp.kb().mode());
            room.state=Room.State.PLAYING;
            room.startLife(red,1000,0);
            room.startLife(blue,1000,0);
            for(int life=0;life<2;life++){
                assertTrue(PvpEngine.enrolled(room,red));
                assertEquals(variant.legacy(),LegacyKits.active(room),variant.id());
                assertEquals(variant.legacy(),LegacyCombat.validTarget(room,blue,red),variant.id());
                if(life==1)room.brokenBeds.add(0);
                assertTrue(Games.commitDeath(room,red,Games.bedRespawn(room,red),3));
                assertFalse(LegacyCombat.validTarget(room,blue,red));
                assertEquals(life==0,room.respawns.containsKey(red));
                if(life==0)room.startLife(red,5000,0);
            }
        }
    }

    @Test void staleLegacySettingsCannotEnableSwordBlockingOrDisableModernShields(){
        var config=new YamlConfiguration();
        var kits=new YamlConfiguration();
        for(String id:List.of("bedwars","bedwars-items")){
            var room=new Room("modern",UUID.randomUUID(),false,config);
            room.matchMode=0;
            room.matchKey=id;
            kits.set("admin-pvp."+id+".legacy.block-hit",true);
            kits.set("admin-pvp."+id+".legacy.rod-damage",3.5);
            kits.set("admin-pvp."+id+".kb.mode","LOW");
            room.pvp=PvpRules.forKit(config,kits,id);
            assertEquals(PvpRules.KbMode.LOW,room.pvp.kb().mode());
            assertFalse(LegacyKits.active(room));
            var equipment=new ItemStack[]{new Equipment(Material.WOODEN_SWORD),new Equipment(Material.SHIELD)};
            // Serverless stacks have no component delegate. Any legacy component write would fail here.
            assertDoesNotThrow(()->LegacyCombat.prepare(room,equipment));
        }
    }

    @Test void invitationAndEditorExposeOnlyTheSelectedCombatControls()throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        var rules=PvpRules.defaults().withLegacy(new PvpRules.Legacy(true,3.5,true));
        for(var variant:VARIANTS){
            for(String key:List.of("legacyBlock","legacyRod","legacyMute"))
                assertEquals(variant.legacy(),PvpMenu.visible(key,variant.id()),variant.id());
            for(String key:List.of("kb","shields","shieldLimit","horizontal","vertical","sync"))
                assertEquals(!variant.legacy(),PvpMenu.visible(key,variant.id()),variant.id());
            var text=String.join(" ",PvpInvitation.lines(messages,variant.id(),rules));
            assertEquals(variant.legacy(),text.contains("剑防砍")&&text.contains("3.5"),variant.id());
            assertEquals(!variant.legacy(),text.contains("盾牌同步"),variant.id());
            assertFalse(text.contains("{"),variant.id());
        }
    }

    private static final class Equipment extends ItemStack {
        private final Material type;
        Equipment(Material type){this.type=type;}
        @Override public boolean isEmpty(){return false;}
        @Override public Material getType(){return type;}
    }
}

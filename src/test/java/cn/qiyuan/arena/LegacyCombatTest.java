package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class LegacyCombatTest {
    private static final double EPS=1e-8;
    @Test void entryPointsAndPermissions()throws Exception{
        assertTrue(LegacyKits.picker("1.8"));
        assertEquals("legacy",MatchFlow.key("1.8pvp"));
        assertEquals("legacy",MatchFlow.key("legacy-classic"));
        assertThrows(IllegalArgumentException.class,()->MatchFlow.key("legacy-other"));
        assertEquals(List.of("legacy","legacy-uhc","legacy-pot","legacy-bedwars","legacy-bedwars-items"),LegacyKits.ALL);
        for(var kit:LegacyKits.ALL){
            assertEquals(kit,MatchFlow.key(kit));
            assertTrue(Loadouts.known(kit));
            assertTrue(Menus.reservedKit(kit));
            boolean beds=BedWars.kit(kit);
            assertTrue(Menus.specialAdminKit(kit));
            assertFalse(ArenaLobby.choices(0).contains(kit));
            for(int mode:List.of(0,1))assertTrue(MatchFlow.supports(mode,kit));
            assertEquals(!beds,MatchFlow.supports(2,kit));
            assertEquals(!beds,MatchFlow.supportsDuo(kit));
            for(int mode:List.of(3,4)){
                assertFalse(MatchFlow.supports(mode,kit));
                assertFalse(ArenaLobby.choices(mode).contains(kit));
            }
            assertEquals("arena.duel.legacy",MatchFlow.permission(kit));
            for(String descriptor:List.of("plugin.yml","paper-plugin.yml"))
                assertTrue(ConfigTest.resource(descriptor).getBoolean("permissions."+MatchFlow.permission(kit)+".default"));
            assertEquals("legacy",LegacyKits.parent(kit));
            assertEquals(beds?"bedwars":"round",MatchFlow.mapGroup(kit));
            assertNull(MatchFlow.poolFor(kit,false,null));
            if(!beds)assertEquals(Games.LargeMode.MACE,MatchFlow.poolFor(kit,true,null));
        }
        assertTrue(ArenaLobby.choices(1).contains("legacy"));
        assertTrue(ArenaLobby.choices(2).contains("legacy"));
        assertFalse(LegacyKits.contains("pot"));
        assertFalse(LegacyKits.contains("legacy-old"));
        assertTrue(LegacyKits.uhc("legacy-uhc"));
        assertFalse(LegacyKits.uhc("legacy"));
    }
    @Test void catalogMigrationIsAdditiveAndPotHasOneSource()throws Exception{
        var kits=ConfigTest.resource("kits.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",10);
        owner.set("kits.pot.items",List.of(Map.of("slot",1,"material","SPLASH_POTION")));
        owner.set("kits.custom.display-name","服主");
        FilesConfig.mergeCatalog(owner,kits,"kits");
        for(var kit:List.of("legacy","legacy-uhc")){
            var slots=new HashSet<Object>();
            var materials=new HashSet<Object>();
            for(var row:owner.getMapList("legacy-kits."+kit+".items")){
                assertTrue(slots.add(row.get("slot")));
                materials.add(row.get("material"));
            }
            assertTrue(materials.containsAll(List.of("DIAMOND_SWORD","FISHING_ROD","BOW","ARROW")));
            assertFalse(materials.contains("SHIELD"));
            assertTrue(slots.containsAll(List.of(36,37,38,39)));
            if(kit.endsWith("uhc"))assertTrue(materials.containsAll(List.of("WATER_BUCKET","LAVA_BUCKET","GOLDEN_APPLE","COBBLESTONE")));
        }
        assertFalse(owner.contains("legacy-kits.legacy-pot"));
        assertEquals(1,owner.getList("kits.pot.items").size());
        assertEquals("服主",owner.getString("kits.custom.display-name"));
        owner.set("legacy-kits.legacy.items",List.of(Map.of("slot",0,"material","IRON_SWORD")));
        FilesConfig.mergeCatalog(owner,kits,"kits");
        assertEquals(1,owner.getList("legacy-kits.legacy.items").size());
    }
    @Test void distinctQueueTicketsAndSpectatorScope(){
        var a=UUID.randomUUID();var b=UUID.randomUUID();
        var room=new Room("legacy",a,false,new YamlConfiguration());
        room.matchMode=0;room.state=Room.State.PLAYING;
        room.members.put(a,0);room.members.put(b,1);room.alive.addAll(List.of(a,b));
        for(var kit:LegacyKits.ALL){
            room.matchKey=kit;
            assertEquals(List.of(room),ArenaLobby.watchableRooms(List.of(room),r->r.state==Room.State.PLAYING));
            assertTrue(LegacyCombat.validTarget(room,a,b));
            assertFalse(LegacyCombat.validTarget(room,a,a));
            room.members.put(b,0);assertFalse(LegacyCombat.validTarget(room,a,b));room.members.put(b,1);
            room.spectators.add(b);assertFalse(LegacyCombat.validTarget(room,a,b));room.spectators.clear();
            room.exited.add(a);assertFalse(LegacyCombat.validTarget(room,a,b));room.exited.clear();
            room.matchMode=1;
            assertTrue(LegacyKits.active(room));
            assertTrue(LegacyCombat.validTarget(room,a,b));
            assertTrue(LegacyCombat.validTarget(room,b,a));
            room.preparation=new RoundReady();
            assertTrue(LegacyCombat.loadoutMember(room,b));
            assertFalse(LegacyCombat.validTarget(room,b,a));
            room.preparation=null;
            room.alive.remove(b);
            assertFalse(LegacyCombat.loadoutMember(room,b));
            assertFalse(LegacyCombat.validTarget(room,a,b));
            room.alive.add(b);
            room.matchMode=4;assertFalse(LegacyCombat.validTarget(room,b,a));
            room.matchMode=5;assertFalse(LegacyKits.active(room));room.matchMode=0;
            room.state=Room.State.RESETTING;assertFalse(LegacyCombat.validTarget(room,a,b));room.state=Room.State.PLAYING;
        }
        room.matchKey="sword";assertFalse(LegacyCombat.validTarget(room,a,b));
        assertFalse(LegacyCombat.loadoutMember(room,b));
    }
    @Test void scopedMenuAndSettingsSurviveInvitationAndKitSwitch()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var menus=ConfigTest.resource("menus/main.yml");
        var kits=ConfigTest.resource("kits.yml");
        var base=PvpRules.read(config);
        assertEquals(PvpRules.Legacy.DEFAULT,base.legacy());
        var initial=new PvpMenu.Draft(base);
        var edited=initial.change("legacyBlock",true).change("legacyRod",false).change("legacyRod",false,true)
                .change("legacyMute",true).change("crafting",false).rules();
        assertFalse(edited.legacy().block());
        assertFalse(edited.legacy().mute());
        assertEquals(.6,edited.legacy().rodDamage(),EPS);
        assertEquals(10,initial.change("legacyRod",true).rules().legacy().rodDamage(),EPS);
        assertTrue(base.legacy().block());
        var kb=edited.legacy().kb().change(LegacyKnockback.Field.ROD_H,false,true);
        edited=edited.withLegacy(edited.legacy().withKb(kb));
        edited.saveKit(kits,"legacy",base);
        assertEquals(edited,PvpRules.forKit(config,kits,"legacy"));
        assertEquals(base,PvpRules.forKit(config,kits,"pot"));
        assertEquals(edited,edited.switchDefaults(base,base));
        assertEquals(edited,PvpRules.select(1,"legacy",config,edited));
        assertEquals(edited,PvpRules.select(2,"legacy",config,edited));
        assertEquals(base,PvpRules.select(0,"legacy",config,edited));
        var messages=ConfigTest.resource("messages.yml");
        assertTrue(messages.getString("kit-legacy-no-space","").contains("副手"));
        var text=String.join(" ",PvpInvitation.lines(messages,"legacy",edited));
        assertTrue(text.contains("0.6")&&text.contains("0.45")&&text.contains("防砍"));
        assertFalse(text.contains("{")||text.contains("盾牌同步"));
        assertFalse(String.join(" ",PvpInvitation.lines(messages,"pot",edited)).contains("防砍"));
        var options=new HashSet<Integer>();options.add(22);
        for(var kit:LegacyKits.ALL){
            String path="arena."+LegacyKits.path(kit);
            assertTrue(options.add(menus.getInt(path+".slot")));
            assertNotNull(menus.getString(path+".name"));
        }
        assertTrue(menus.contains("titles.legacy-loadouts"));
        for(String key:List.of("legacyBlock","legacyRod","legacyMute")){
            assertTrue(PvpMenu.visible(key,"legacy-pot"));
            assertFalse(PvpMenu.visible(key,"sword"));
            assertFalse(PvpMenu.visible(key,""));
        }
        var unique=new HashSet<Integer>();unique.add(menus.getInt("pvp.back"));
        for(String field:PvpMenu.FIELDS)if(PvpMenu.visible(field,"legacy"))
            assertTrue(unique.add(menus.getInt("pvp.fields."+field+".slot")),field);
        assertTrue(unique.add(menus.getInt("pvp.fields.kb.slot")));
        assertFalse(PvpMenu.visible("kb","legacy"));
        assertTrue(PvpMenu.visible("kb","pot"));
    }
    @Test void allNineKbFieldsAdjustIndependentlyAndPersist()throws Exception{
        var menus=ConfigTest.resource("menus/main.yml");
        var config=ConfigTest.resource("config.yml");
        var owner=new YamlConfiguration();
        var original=PvpRules.read(config);
        var slots=new HashSet<Integer>();
        slots.add(menus.getInt("pvp.legacy-kb.back"));
        for(var f:LegacyKnockback.Field.values()){
            int slot=menus.getInt("pvp.legacy-kb.fields."+f.key+".slot",-1);
            assertTrue(slot>=0&&slot<36&&slots.add(slot),f.key);
            assertTrue(config.contains("pvp."+f.path()));
            var profile=original.legacy().kb();
            for(boolean shift:List.of(false,true)){
                var changed=profile.change(f,false,shift);
                assertEquals(profile,changed.change(f,true,shift));
                assertEquals(f.initial+(shift?5:1),changed.values().get(f));
                var edited=original.withLegacy(original.legacy().withKb(changed));
                edited.saveKit(owner,"legacy-uhc",original);
                assertEquals(edited,PvpRules.forKit(config,owner,"legacy-uhc"));
                assertEquals(edited.legacy(),edited.withStartFood(15).withKb(PvpRules.Kb.preset(PvpRules.KbMode.HIGH)).legacy());
                assertEquals(original.kb(),edited.kb());
                assertEquals(original,PvpRules.forKit(config,owner,"uhc"));
            }
        }
        assertEquals(10,slots.size());
    }
    @Test void knockbackUsesOneDragAndSeparateRodAirSprintAndCap(){
        var kb=LegacyKnockback.DEFAULT;
        var current=new Vector(.2,.3,-.2);
        var line=new Vector(4,4,0);
        var plain=kb.impulse(current,line,0,true,false,false,0);
        assertEquals(.5,current.getX()+plain.getX(),EPS);
        assertEquals(.4,current.getY()+plain.getY(),EPS);
        assertEquals(-.1,current.getZ()+plain.getZ(),EPS);
        var sprint=kb.impulse(current,line,0,true,false,true,0);
        assertEquals(.5,current.getY()+sprint.getY(),EPS);
        assertEquals(.4,current.getZ()+sprint.getZ(),EPS);
        assertEquals(plain,kb.impulse(current,line,0,true,true,true,2));
        var custom=new LegacyKnockback(Map.of(LegacyKnockback.Field.ROD_H,60,LegacyKnockback.Field.AIR,50));
        assertEquals(.3,custom.impulse(new Vector(),line,0,false,true,false,0).getX(),EPS);
        assertEquals(.2,custom.impulse(new Vector(),line,0,false,false,false,0).getX(),EPS);
        assertEquals(.4,custom.impulse(new Vector(),new Vector(),0,true,false,false,0).getZ(),EPS);
        assertEquals(new Vector(.2,.3,-.2),current);
    }
    @Test void groundGravityDoesNotReduceLaunchAndRodHasItsOwnRise(){
        var kb=new LegacyKnockback(Map.of(LegacyKnockback.Field.ROD_V,55,LegacyKnockback.Field.ROD_H,41));
        var current=new Vector(0,-.0784,0);
        var line=new Vector(4,0,0);
        var normal=kb.impulse(current,line,0,true,false,false,0);
        var rod=kb.impulse(current,line,0,true,true,false,0);
        assertEquals(.4,current.getY()+normal.getY(),EPS);
        assertEquals(.55,current.getY()+rod.getY(),EPS);
        assertEquals(.41,rod.getX(),EPS);
        assertEquals(.3608,current.getY()+kb.impulse(current,line,0,false,false,false,0).getY(),EPS);
        assertEquals(.50,current.getY()+kb.impulse(current,line,0,true,false,true,0).getY(),EPS);
    }
    @Test void allAxeMaterialsHaveExactlySixBeforeDefense(){
        for(Material axe:List.of(Material.WOODEN_AXE,Material.STONE_AXE,Material.IRON_AXE,
                Material.GOLDEN_AXE,Material.COPPER_AXE,Material.DIAMOND_AXE,Material.NETHERITE_AXE)){
            assertTrue(LegacyCombat.axe(axe));
            assertEquals(6,LegacyCombat.baseDamage(axe));
            for(double modern:List.of(.1,1d,6d,9d,12d,100d))
                assertEquals(6,LegacyCombat.weaponDamage(axe,5,true,modern));
            for(int sharp:List.of(0,1,5,255))for(boolean crit:List.of(false,true))
                for(int strength:List.of(0,1,2,20))for(int weakness:List.of(0,1,2,20))
                    assertEquals(6,LegacyCombat.weaponDamage(axe,sharp,crit,strength,weakness),axe.name());
        }
        assertFalse(LegacyCombat.axe(Material.DIAMOND_PICKAXE));
        assertFalse(LegacyCombat.axe(Material.IRON_HOE));
        assertEquals(3.5,LegacyCombat.blockDamage(6),EPS);
    }
    @Test void ordinaryToolsAndEffectsUseLegacyOrder(){
        assertEquals(3,LegacyCombat.baseDamage(Material.WOODEN_PICKAXE));
        assertEquals(4,LegacyCombat.baseDamage(Material.STONE_PICKAXE));
        assertEquals(5,LegacyCombat.baseDamage(Material.IRON_PICKAXE));
        assertEquals(6,LegacyCombat.baseDamage(Material.DIAMOND_PICKAXE));
        assertEquals(2,LegacyCombat.baseDamage(Material.GOLDEN_SHOVEL));
        assertEquals(5,LegacyCombat.baseDamage(Material.DIAMOND_SHOVEL));
        assertEquals(1,LegacyCombat.baseDamage(Material.DIAMOND_HOE));
        assertEquals(1,LegacyCombat.baseDamage(Material.FISHING_ROD));
        assertEquals(18.4,LegacyCombat.weaponDamage(Material.DIAMOND_SWORD,0,false,1,0),EPS);
        assertEquals(7.5,LegacyCombat.weaponDamage(Material.DIAMOND_SWORD,0,false,0,1),EPS);
        assertEquals(7*3.6*1.5+2.5,LegacyCombat.weaponDamage(Material.DIAMOND_SWORD,2,true,2,2),EPS);
        assertEquals(0,LegacyCombat.weaponDamage(Material.AIR,0,true,1,2),EPS);
        assertEquals(1.5,LegacyCombat.weaponDamage(Material.AIR,0,true,0,0),EPS);
        assertEquals(9,LegacyCombat.weaponDamage(Material.DIAMOND_PICKAXE,0,true,0,0),EPS);
    }
    @Test void fallingCritDoesNotRequireModernChargeOrSprintReset(){
        assertTrue(LegacyCombat.critical(.01,false,false,false,false,false));
        assertFalse(LegacyCombat.critical(0,false,false,false,false,false));
        assertFalse(LegacyCombat.critical(1,true,false,false,false,false));
        assertFalse(LegacyCombat.critical(1,false,true,false,false,false));
        assertFalse(LegacyCombat.critical(1,false,false,true,false,false));
        assertFalse(LegacyCombat.critical(1,false,false,false,true,false));
        assertFalse(LegacyCombat.critical(1,false,false,false,false,true));
    }
    @Test void modernPrecheckLetsStrongerHitsReachTheExistingDamageEvent(){
        assertEquals(0,LegacyCombat.floorBonus(6,6,0,0));
        assertEquals(0,LegacyCombat.floorBonus(6,6,6,0));
        assertEquals(0,LegacyCombat.floorBonus(2,6,7,1));
        assertEquals(4,LegacyCombat.floorBonus(2,6,5,1));
        assertTrue(LegacyCombat.floorBonus(0,6,0,2)-8>=6);
        assertEquals(4,LegacyCombat.floorBonus(8,12,8,0));
        assertEquals(0,LegacyCombat.floorBonus(0,0,0,3));
    }
    @Test void restoreKeepsExistingExemptionsAndNeverDisablesHitboxes(){
        UUID prior=UUID.randomUUID(), peer=UUID.randomUUID(), other=UUID.randomUUID();
        var existing=new HashSet<>(Set.of(prior));
        var owned=new HashSet<UUID>();
        LegacyCombat.exempt(existing,owned,prior);
        LegacyCombat.exempt(existing,owned,peer);
        LegacyCombat.exempt(existing,owned,peer);
        existing.add(other);
        assertEquals(Set.of(peer),owned);
        existing.removeAll(owned);
        assertEquals(Set.of(prior,other),existing);
    }
    @Test void playerPushIsDisabledOnlyForLiveLegacyFighters(){
        UUID id=UUID.randomUUID();
        var room=new Room("legacy",id,false,new YamlConfiguration());
        room.matchMode=0;
        room.state=Room.State.PLAYING;
        room.members.put(id,0);
        room.alive.add(id);
        for(String kit:LegacyKits.ALL){
            room.matchKey=kit;
            assertTrue(PlateRules.noPush(room,id));
            room.spectators.add(id);
            assertFalse(PlateRules.noPush(room,id));
            room.spectators.clear();
            room.alive.remove(id);
            assertFalse(PlateRules.noPush(room,id));
            room.alive.add(id);
        }
        for(String kit:List.of("pot","sword","uhc","rogue-draft","kakeng","flash",BedWars.KIT)){
            room.matchKey=kit;
            assertFalse(PlateRules.noPush(room,id));
        }
        assertFalse(PlateRules.noPush(null,id));
    }
    @Test void craftedAndPickedUpWeaponsHaveTheSameRulesAsIssuedWeapons(){
        for(Material type:List.of(Material.IRON_SWORD,Material.WOODEN_AXE,Material.COPPER_AXE,
                Material.GOLDEN_PICKAXE,Material.DIAMOND_SHOVEL,Material.STONE_HOE,Material.SHIELD))
            assertTrue(LegacyInteractions.combatItem(type));
        for(Material type:List.of(Material.WHITE_WOOL,Material.POTION,Material.GOLDEN_APPLE,
                Material.WATER_BUCKET,Material.ARROW,Material.BOW,Material.FISHING_ROD))
            assertFalse(LegacyInteractions.combatItem(type));
    }
    @Test void preCooldownDamageAndModernSoundFiltering(){
        assertEquals(8,LegacyCombat.weaponDamage(Material.DIAMOND_SWORD,0,false,0,0));
        assertEquals(15.75,LegacyCombat.weaponDamage(Material.DIAMOND_SWORD,3,true,0,0),EPS);
        assertEquals(6,LegacyCombat.weaponDamage(Material.DIAMOND_AXE,0,false,0,0));
        assertEquals(1,LegacyCombat.weaponDamage(Material.AIR,0,false,0,0));
        assertEquals(4.5,LegacyCombat.blockDamage(8));
        assertEquals(.5,LegacyCombat.blockDamage(.5));
        assertEquals(.8,LegacyCombat.armorFraction(22),EPS);
        assertEquals(.6,LegacyCombat.armorFraction(15),EPS);
        for(String action:List.of("sweep","weak","strong","crit","knockback","nodamage"))
            assertTrue(LegacyCombat.mutedSound("entity.player.attack."+action));
        for(String saved:List.of("entity.player.hurt","entity.arrow.hit_player","entity.splash_potion.break","ui.button.click"))
            assertFalse(LegacyCombat.mutedSound(saved));
    }
}

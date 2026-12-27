package cn.qiyuan.arena;

import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static cn.qiyuan.arena.ConfigTest.resource;
import static org.junit.jupiter.api.Assertions.*;

class ArenaMapRotationTest {
    static final List<String> ROUND_IDS=List.of("r06","r09","r10","r11","r12","r13","r14","r15","r16","r17","r19","r21","r23","r25","r26","r28","r30","r31","r34","r36","r39","r40","r44","r47","r48","r54");
    static final List<String> COURTS=List.of(
            "rt01","rt02","rt03","rt04","rt05","rt07","rt10","rt11","rt12","rt13","rt14","rt15","rt16",
            "rt17","rt18","rt19","rt20","rt21","rt22","rt23","rt24","rt25","rt26","rt27","rt28","rt29","rt30","rt31","rt32","rt33","rt34","rt36","rt37","rt38","rt39","rt40","rt41","rt42","rt43","rt44","rt45","rt46",
            "sc01","sc02","sc03","sq01","sq02","sq03","sq05","sq08","sq09","sq10","sq11","sq12","sq13","sq14","sq15","sq16",
            "sq17","sq18","sq19","sq20","sq22","sq23","sq25","sq26","sq27","sq28","sq29","sq32","sq34","sq35","sq37","sq39","sq40","sq41","sq46");
    static final List<String> ISLANDS=List.of("bd01","bd02","bd03","bd06","bd07","bd08","bd11","bd15","bd16","bd19","bd20",
            "bd23","bd24","bd26","bd28","bd32","bd33","bd34","bd36","bd37","bd38","bd39","bd40","bd41","bd44","bd45","bd47","bd49");
    static final List<String> DUEL_IDS=java.util.stream.Stream.concat(ROUND_IDS.stream(),COURTS.stream()).toList();

    @Test void swordAndFlashShareOnlySelectedDuelMaps() throws Exception {
        var config=resource("config.yml");
        var registered=Objects.requireNonNull(resource("maps.yml").getConfigurationSection("maps")).getKeys(false);
        var maps=Games.roundPool(config.getStringList("duels.map-pool"),config.getString("duels.default-map",""),registered);
        assertEquals(103,maps.size());
        assertEquals(DUEL_IDS,maps);
        String last="";
        for(int i=0;i<maps.size()*3;i++){
            last=Games.rotate(maps,last);
            assertEquals(DUEL_IDS.get(i%103),last);
        }
        assertEquals("r06",Games.rotate(maps,"removed"));
        assertThrows(IllegalArgumentException.class,()->Games.rotate(List.of(),"r02"));
    }

    @Test void rotationSkipsUnpublishedTemplatesAndStopsAtTheFirstUsableOne(){
        var checked=new ArrayList<String>();
        assertEquals("r54",Games.rotate(ROUND_IDS,"r47",id->{checked.add(id);return id.equals("r54");}));
        assertEquals(List.of("r48","r54"),checked);
        checked.clear();
        assertEquals("r06",Games.rotate(ROUND_IDS,"r54",id->{checked.add(id);return true;}));
        assertEquals(List.of("r06"),checked);
        checked.clear();
        assertThrows(IllegalArgumentException.class,()->Games.rotate(ROUND_IDS,"r13",id->{checked.add(id);return false;}));
        assertEquals(26,checked.size());assertEquals(Set.copyOf(ROUND_IDS),Set.copyOf(checked));
    }

    @Test void mapAndPresetPickerIncludeTheLastSlotAndUseFreshPagesAfterChanges() throws Exception {
        var maps=resource("maps.yml");
        var presets=resource("presets.yml");
        var ids=new ArrayList<>(Objects.requireNonNull(presets.getConfigurationSection("presets")).getKeys(false));
        assertEquals(34,ids.size());
        assertEquals("r54",Menus.pageItems(ROUND_IDS,0).get(25));
        assertEquals("team_r54",Menus.pageItems(ids,0).get(25));
        assertEquals("crystal_c04",Menus.pageItems(ids,0).get(33));
        assertEquals("R54 · 光棱雪山",Menus.numberedName("r54",maps.getString("maps.r54.display-name","")));
        assertEquals("R54 · 双人组队 · 光棱雪山",Menus.numberedName("r54",presets.getString("presets.team_r54.display-name","")));
        assertEquals("R54 · 已编号",Menus.numberedName("r54","R54 · 已编号"));
        assertEquals("自定名称",Menus.numberedName("owner_map","自定名称"));
        while(ids.size()<45)ids.add("custom_"+ids.size());
        ids.add("owner_id");
        assertEquals(45,Menus.pageItems(ids,0).size());
        assertEquals(List.of("owner_id"),Menus.pageItems(ids,1));
        ids.removeLast();
        assertEquals(ids,Menus.pageItems(ids,1));
        assertTrue(Menus.pageItems(List.of(),999).isEmpty());
    }

    @Test void publicTeamSwitchesBindOnlyTheMatchingPublishedTeamPreset() throws Exception {
        var presets=resource("presets.yml");
        var r=new Room("host",UUID.randomUUID(),false,new YamlConfiguration());
        assertTrue(Games.publicTeam(r));
        r.kit="team";r.teamSize=2;r.roundSeconds=1800;
        for(String map:ROUND_IDS){
            r.map=map;r.preset="team_"+map;
            var rules=Objects.requireNonNull(presets.getConfigurationSection("presets."+r.preset));
            assertTrue(Games.publicTeam(r));
            assertTrue(Games.teamPreset(rules,map));
            assertTrue(Games.matchesPreset(r,rules));
            assertFalse(Games.teamPreset(rules,Games.rotate(ROUND_IDS,map)));
        }
        var last=Objects.requireNonNull(presets.getConfigurationSection("presets.team_r54"));
        assertFalse(Games.matchesPreset(r,null));
        assertFalse(Games.teamPreset(null,"r54"));
        last.set("round-seconds",241);
        assertFalse(Games.matchesPreset(r,last));
        last.set("round-seconds",1800);last.set("map","r02");
        assertFalse(Games.matchesPreset(r,last));assertFalse(Games.teamPreset(last,"r54"));
        last.set("map","r54");last.set("kit","crystal");
        assertFalse(Games.matchesPreset(r,last));assertFalse(Games.teamPreset(last,"r54"));
        r.kit="mace";assertFalse(Games.publicTeam(r));
        r.kit="team";r.preset="owner_preset";assertFalse(Games.publicTeam(r));
        r.duel=Room.Duel.FLASH;r.preset="";assertFalse(Games.publicTeam(r));
        assertFalse(Games.publicTeam(new Room("private",UUID.randomUUID(),true,new YamlConfiguration())));
    }

    @Test void onlyVersionThreeDefaultPoolExpandsAndReloadRespectsOwnerChanges() throws Exception {
        var defaults=resource("config.yml");
        var original=List.of("r02","r03","r04","r06");
        var old=new YamlConfiguration();
        old.set("config_version",3);old.set("duels.map-pool",original);
        old.set("duels.boundaries.r03.radius",30.0);
        FilesConfig.merge(old,defaults);
        assertEquals(defaults.getInt("config_version"),old.getInt("config_version"));
        assertEquals(DUEL_IDS,old.getStringList("duels.map-pool"));
        assertEquals(30.0,old.getDouble("duels.boundaries.r03.radius"));
        assertEquals(24.0,old.getDouble("duels.boundaries.r54.radius"));
        old.set("duels.map-pool",original);
        FilesConfig.merge(old,defaults);
        assertEquals(original,old.getStringList("duels.map-pool"));
        for(var pool:List.of(List.of("r06","r02","r04","r03"),List.of("r02","r04"),
                List.of("r02","r03","r04","r06","owner"),List.<String>of())){
            var owner=new YamlConfiguration();
            owner.set("config_version",3);owner.set("duels.map-pool",pool);
            FilesConfig.merge(owner,defaults);
            assertEquals(pool,owner.getStringList("duels.map-pool"));
        }
    }

    @Test void v2CatalogAddsOnlyNewEntriesAndHonorsPriorDeletions() throws Exception {
        for(String kind:List.of("maps","presets")){
            var defaults=resource(kind+".yml");
            var owner=new YamlConfiguration();
            String prefix=kind.equals("maps")?"maps.":"presets.team_";
            owner.set("config_version",2);
            owner.set(prefix+"r09.display-name","已有自选记录");
            FilesConfig.mergeCatalog(owner,defaults,kind);
            assertEquals(defaults.getInt("config_version"),owner.getInt("config_version"));
            assertEquals(kind.equals("maps")?130:25,Objects.requireNonNull(owner.getConfigurationSection(kind)).getKeys(false).size());
            assertEquals("已有自选记录",owner.getString(prefix+"r09.display-name"));
            assertEquals(Set.of("display-name"),Objects.requireNonNull(owner.getConfigurationSection(prefix+"r09")).getKeys(false));
            assertFalse(owner.contains(prefix+"r02"));
            assertFalse(owner.contains(kind.equals("maps")?"maps.c01":"presets.crystal_c01"));
            assertEquals(defaults.getString(prefix+"r54.display-name"),owner.getString(prefix+"r54.display-name"));
            owner.set(prefix+"r54",null);
            FilesConfig.mergeCatalog(owner,defaults,kind);
            assertFalse(owner.contains(prefix+"r54"));
        }
    }

    @Test void defaultPoolUpgradeAddsCourtsWithoutReorderingOrOverwritingOwnerLists()throws Exception{
        var defaults=resource("config.yml");
        var base=new YamlConfiguration();
        base.set("config_version",18);
        base.set("duels.map-pool",ROUND_IDS);
        FilesConfig.merge(base,defaults);
        assertEquals(DUEL_IDS,base.getStringList("duels.map-pool"));
        assertEquals(ISLANDS,base.getStringList("duels.bedwars-maps"));
        assertEquals(28,ISLANDS.size());
        for(String kit:List.of(BedWars.KIT,BedWars.ITEMS))
            assertEquals(1,base.getInt("duels.kit-rounds-to-win."+kit));
        for(int v:List.of(18,19)){
            var custom=new YamlConfiguration();
            custom.set("config_version",v);
            custom.set("duels.bedwars-maps",List.of("bd11"));
            custom.set("duels.map-pool",v==18?ROUND_IDS.reversed():ROUND_IDS);
            FilesConfig.merge(custom,defaults);
            assertEquals(v==18?ROUND_IDS.reversed():ROUND_IDS,custom.getStringList("duels.map-pool"));
            assertEquals(List.of("bd11"),custom.getStringList("duels.bedwars-maps"));
        }
        var all=new ArrayList<>(DUEL_IDS);all.addAll(ISLANDS);
        assertEquals(DUEL_IDS,Games.roundPool(all,"bd11",Set.copyOf(all)));
        assertTrue(Games.roundPool(List.of(),"bd11",Set.copyOf(ISLANDS)).isEmpty());
    }

    @Test void v3AndV4CatalogUpgradeAddsOnlyTheSelectedNewMapsOnce()throws Exception{
        var defaults=resource("maps.yml");
        for(int version:List.of(3,4)){
            var owner=resource("maps.yml");
            owner.set("config_version",version);
            for(String key:COURTS)owner.set("maps."+key,null);
            for(String key:ISLANDS)owner.set("maps."+key,null);
            assertEquals(34,owner.getConfigurationSection("maps").getKeys(false).size());
            FilesConfig.mergeCatalog(owner,defaults,"maps");
            assertEquals(defaults.getConfigurationSection("maps").getKeys(false),owner.getConfigurationSection("maps").getKeys(false));
            owner.set("config_version",version);
            owner.set("maps.r06",null);
            owner.set("maps.m02",null);
            owner.set("maps.c03",null);
            owner.set("maps.bd01.display-name","服主的岛");
            owner.set("maps.rt10",null);
            FilesConfig.mergeCatalog(owner,defaults,"maps");
            assertFalse(owner.contains("maps.r06")||owner.contains("maps.m02")||owner.contains("maps.c03"));
            assertEquals("服主的岛",owner.getString("maps.bd01.display-name"));
            assertTrue(owner.getBoolean("maps.rt10.published"));
            owner.set("maps.bd11",null);
            FilesConfig.mergeCatalog(owner,defaults,"maps");
            assertFalse(owner.contains("maps.bd11"));
        }
    }

    @Test void largePresetMapsCannotSlipIntoRoundRotationEvenWhenMisconfigured() {
        var registered=new LinkedHashSet<>(List.of("m01","c01","c02","r03","r04","m03","r06"));
        assertEquals(List.of("r04","r03","r06"),Games.roundPool(List.of(),"r04",registered));
        assertEquals(List.of("r06","r03"),Games.roundPool(List.of("c01","r06","m01","r03","r03","missing"),"r04",registered));
        assertEquals(List.of(),Games.roundPool(List.of("c01","m01"),"m01",registered));
        assertEquals(List.of(),Games.roundPool(List.of(),"c01",Set.of("m01","c01")));
    }

    @Test void everyPublicLargePresetBindsOneModeMapAndBuildPolicy() throws Exception {
        var presets=resource("presets.yml");
        for(var mode:Games.LargeMode.values()){
            String last="";
            for(String map:mode.maps){
                assertEquals(map,Games.rotate(mode.maps,last));last=map;
                var preset=Objects.requireNonNull(presets.getConfigurationSection("presets."+mode.preset(map)));
                assertTrue(mode.compatible(preset,map));
                assertTrue(Games.compatibleMap(Room.Duel.CUSTOM,mode.kit,map,mode.build));
                assertFalse(Games.compatibleMap(Room.Duel.CUSTOM,mode.kit,map,!mode.build));
                assertFalse(Games.compatibleMap(Room.Duel.CUSTOM,mode.kit,"r02",mode.build));
                assertFalse(Games.compatibleMap(Room.Duel.CUSTOM,"team",map,mode.build));
                for(var duel:List.of(Room.Duel.SWORD,Room.Duel.FLASH)){
                    assertFalse(Games.compatibleMap(duel,mode.kit,map,false));
                    assertTrue(Games.compatibleMap(duel,"","r02",false));
                }
                for(var other:Games.LargeMode.values())if(mode!=other){
                    assertFalse(other.compatible(preset,map));
                    assertFalse(Games.compatibleMap(Room.Duel.CUSTOM,other.kit,map,other.build));
                }
                preset.set("team-size",2);assertFalse(mode.compatible(preset,map));
                preset.set("team-size",1);preset.set("build",!mode.build);assertFalse(mode.compatible(preset,map));
                preset.set("build",mode.build);preset.set("mode","SCORE");assertFalse(mode.compatible(preset,map));
                preset.set("mode","ELIMINATION");preset.set("duel","FLASH");assertFalse(mode.compatible(preset,map));
            }
            assertEquals(mode.maps.getFirst(),Games.rotate(mode.maps,last));
        }
    }

    @Test void oldEditorsKeepTheirExistingDuelMapWhenAddingTheRotation() throws Exception {
        var target=new YamlConfiguration();
        target.set("duels.default-map","colosseum");
        FilesConfig.merge(target,resource("config.yml"));
        assertEquals(List.of("colosseum"),target.getStringList("duels.map-pool"));
        target.set("duels.map-pool",List.of("review","colosseum"));
        FilesConfig.merge(target,resource("config.yml"));
        assertEquals(List.of("review","colosseum"),target.getStringList("duels.map-pool"));
    }

    @Test void stalePageNumberIsClampedWhenRoomsDisappear(){
        assertEquals(0,Menus.validPage(3,0));assertEquals(0,Menus.validPage(1,45));
        assertEquals(1,Menus.validPage(2,46));assertEquals(1,Menus.validPage(2,90));
        assertEquals(2,Menus.validPage(2,91));assertEquals(0,Menus.validPage(-1,91));
    }

    @Test void staleListingCannotJoinOrSpectateEvenIfIdWasReused(){
        var games=new Games(null);
        var old=new Room("old",UUID.randomUUID(),false,new YamlConfiguration());
        for(boolean reused:List.of(false,true)){
            if(reused)games.rooms.put(old.id,new Room(old.id,UUID.randomUUID(),false,new YamlConfiguration()));
            // No player or plugin is attached. An attempted capture or player lookup would fail this test.
            assertEquals("房间已解散，请重新选择。",assertThrows(IllegalArgumentException.class,()->games.join(null,old)).getMessage());
            assertEquals("房间已解散，请重新选择。",assertThrows(IllegalArgumentException.class,()->games.spectate(null,old)).getMessage());
            assertTrue(old.members.isEmpty());assertTrue(old.spectators.isEmpty());
        }
    }

    @Test void customPresetsExposeTheirActualModeAndPermissionToAllViews(){
        var room=new Room("choice",UUID.randomUUID(),false,new YamlConfiguration());
        for(var mode:Games.LargeMode.values()){
            room.kit=mode.kit;room.map=mode.maps.getFirst();
            assertEquals(mode.title+" · 回合淘汰",room.modeName());
            assertEquals("arena.duel."+mode.kit,Games.permission(room));
            room.duel=Room.Duel.FLASH;
            assertEquals("闪光决斗 · 回合淘汰",room.modeName());
            assertEquals("arena.duel.flash",Games.permission(room));
            room.duel=Room.Duel.CUSTOM;
        }
        room.kit="team";room.map="r02";
        assertEquals("回合淘汰",room.modeName());
        assertEquals("arena.use",Games.permission(room));
    }

    @Test void reviewedReleaseReplacesItsOwnPoolAndPreservesCustomData() throws Exception {
        var config=resource("config.yml");
        var previous=List.of("r02","r03","r04","r06","r07","r08","r09","r10","r11","r12","r13","r14","r15","r16","r17","r19","r21","r22","r23","r25","r26","r28","r30","r31","r34","r35","r36","r37","r38","r39","r40","r41","r44","r47","r48","r52","r54");
        var old=new YamlConfiguration();
        old.set("config_version",4);old.set("duels.map-pool",previous);old.set("duels.default-map","r02");
        FilesConfig.merge(old,config);
        assertEquals(DUEL_IDS,old.getStringList("duels.map-pool"));
        assertEquals("r06",old.getString("duels.default-map"));
        var custom=new YamlConfiguration();
        custom.set("config_version",4);custom.set("duels.map-pool",List.of("owner","r15"));
        custom.set("duels.default-map","owner");FilesConfig.merge(custom,config);
        assertEquals(List.of("owner","r15"),custom.getStringList("duels.map-pool"));
        assertEquals("owner",custom.getString("duels.default-map"));
        var maps=resource("maps.yml");var rules=resource("presets.yml");
        for(String id:List.of("r02","r03","r04","r07","r08","r22","r35","r37","r38","r41","r52")){
            assertFalse(config.contains("duels.boundaries."+id));
            assertFalse(maps.contains("maps."+id));
            assertFalse(rules.contains("presets.team_"+id));
        }
    }
}

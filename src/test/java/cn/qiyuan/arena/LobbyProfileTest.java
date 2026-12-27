package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LobbyProfileTest {
    @Test void realStatsAndNewPlayers(){
        var first=LobbyProfiles.profileValues("First",1199,0,0,0,0,0);
        assertEquals("不足 1 分钟",first.get("playtime"));
        assertEquals("暂无对局",first.get("winrate"));
        var stats=LobbyProfiles.profileValues("Target",1200*123,18,9,6,3,1);
        assertEquals("Target",stats.get("player"));
        assertEquals("2 小时 3 分钟",stats.get("playtime"));
        assertEquals("2.00",stats.get("kd"));
        assertEquals(10L,stats.get("matches"));
        assertEquals("60.0%",stats.get("winrate"));
        assertEquals("2 分钟",LobbyProfiles.profileValues("T",2400,1,1,0,1,0).get("playtime"));
    }
    @Test void onlyMatchmakingUpdatesCareerCombatAmongManagedModes(){
        UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        Room room=new Room("test",a,false,new YamlConfiguration());
        room.members.put(a,0);room.members.put(b,1);
        assertTrue(room.countsCareerCombat());
        room.matchMode=0;
        assertTrue(room.countsCareerCombat());
        room.duo=true;
        assertTrue(room.countsCareerCombat());
        room.duo=false;
        room.matchMode=3;
        assertFalse(room.countsCareerCombat());
        assertThrows(IllegalArgumentException.class,()->MatchFlow.modeTitle(3));
        for(int mode:List.of(1,2,4)){
            room.matchMode=mode;
            assertFalse(room.countsCareerCombat(),MatchFlow.modeTitle(mode));
        }
    }
    @Test void privateDuelsAndTeamSplitsSettleBothSides(){
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),mate=UUID.randomUUID();
        for(int mode:List.of(1,2)){
            Room room=new Room("duel",a,true,new YamlConfiguration());
            room.matchMode=mode;room.round=1;
            room.members.put(a,0);room.members.put(b,1);
            if(mode==2)room.members.put(mate,0);
            room.startResults();
            var results=new HashMap<UUID,String>();
            room.finishResults(OptionalInt.of(0),results::put);
            assertEquals(mode==1?Map.of(a,"wins",b,"losses"):Map.of(a,"wins",b,"losses",mate,"wins"),results);
        }
    }
    @Test void matchNotRoundAndNoDoubleResult(){
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID(),spectator=UUID.randomUUID();
        Room room=new Room("test",a,false,new YamlConfiguration());
        room.members.put(a,0);room.members.put(b,1);room.members.put(c,1);room.spectators.add(spectator);
        var results=new HashMap<UUID,String>();
        room.round=1;
        room.startResults();room.finishResults(OptionalInt.of(1),results::put);
        assertEquals(Map.of(a,"losses",b,"wins",c,"wins"),results);
        results.clear();
        room.startResults();
        assertNotNull(room.pendingResults.remove(c));
        room.round=2;room.startResults();
        room.finishResults(OptionalInt.of(1),results::put);
        assertEquals(Map.of(a,"losses",b,"wins"),results);
        room.finishResults(OptionalInt.empty(),(id,s)->fail("duplicate result"));
        room.round=1;room.startResults();
        room.finishResults(OptionalInt.empty(),results::put);
        assertEquals(Map.of(a,"draws",b,"draws",c,"draws"),results);
    }
    @Test void promoteExistingDecorationsAndKeepEdits()throws Exception{
        var file=new YamlConfiguration();
        String key="pages.arena-profile.";
        file.set(key+"size",27);file.set(key+"rows",5);
        var order=new ArrayList<>(java.util.stream.IntStream.range(0,54).boxed().toList());
        Collections.swap(order,8,22);Collections.swap(order,31,35);
        file.set(key+"order",order);
        file.set(key+"slots.31.model","minecraft:bell");
        file.set(key+"slots.31.decoration",true);
        file.set(key+"slots.31.name","钟");
        file.set(key+"slots.31.glint",true);
        file.set(key+"slots.34.model","minecraft:redstone");
        file.set(key+"slots.34.decoration",true);
        file.set(key+"slots.34.name","自定义");
        FilesConfig.migrateProfile(file);
        Studio.validate(file);
        assertEquals(45,file.getInt(key+"size"));assertEquals(order,file.getIntegerList(key+"order"));
        assertFalse(file.contains(key+"slots.31.decoration"));assertFalse(file.contains(key+"slots.31.name"));
        assertTrue(file.getBoolean(key+"slots.31.glint"));assertEquals("自定义",file.getString(key+"slots.34.name"));
        assertEquals("minecraft:redstone",file.getString(key+"slots.34.model"));
        String migrated=file.saveToString();FilesConfig.migrateProfile(file);assertEquals(migrated,file.saveToString());
        var blank=new YamlConfiguration();FilesConfig.migrateProfile(blank);
        assertEquals(22,blank.getIntegerList(key+"order").get(8));assertEquals(45,blank.getIntegerList(key+"order").size());
        var old=new YamlConfiguration();
        old.set("profile.info.lore",List.of("&7击杀  &f{kills}","&7死亡  &f{deaths}","&7K/D  &a{kd}"));
        var defaults=ConfigTest.resource("menus/main.yml");
        FilesConfig.merge(old,defaults);
        assertEquals(defaults.getStringList("profile.info.lore"),old.getStringList("profile.info.lore"));
        assertEquals(31,old.getInt("profile.settings.slot"));
        old.set("profile.info.lore",List.of("服主自定"));
        FilesConfig.merge(old,defaults);assertEquals(List.of("服主自定"),old.getStringList("profile.info.lore"));
    }
    @Test void migrateShippedSettingsTooltipWithoutOverwritingOwnerLayout()throws Exception{
        var old=new YamlConfiguration();
        var defaults=ConfigTest.resource("menus/main.yml");
        old.set("config_version",defaults.getInt("config_version"));
        old.set("profile.settings.slot",32);
        old.set("profile.settings.material","LANTERN");
        old.set("profile.settings.name","&e我的设置");
        old.set("profile.settings.lore",List.of("&7只调整你自己的偏好","","&e点击打开个人设置"));
        FilesConfig.merge(old,defaults);
        assertEquals("&e{player} 的设置",old.getString("profile.settings.name"));
        assertEquals(defaults.getStringList("profile.settings.lore"),old.getStringList("profile.settings.lore"));
        assertEquals(32,old.getInt("profile.settings.slot"));
        assertEquals("LANTERN",old.getString("profile.settings.material"));
        old.set("profile.settings.name","&e查看 {player} 的偏好");
        FilesConfig.merge(old,defaults);
        assertEquals("&e查看 {player} 的偏好",old.getString("profile.settings.name"));
    }
    @Test void studioModelDoesNotReplaceTheLiveSettingsTooltip(){
        var slot=new YamlConfiguration();
        slot.set("model","minecraft:bell");
        slot.set("glint",true);
        slot.set("name","&e我的设置");
        slot.set("lore",List.of("&7只调整你自己的偏好"));
        slot.set("inheritLore",List.of(0));
        var styled=Studio.profileSettingsStyle(slot);
        assertEquals("minecraft:bell",styled.getString("model"));
        assertTrue(styled.getBoolean("glint"));
        assertFalse(styled.contains("name"));
        assertFalse(styled.contains("lore"));
        assertFalse(styled.contains("inheritLore"));
        assertEquals("&e我的设置",slot.getString("name"));
    }
}

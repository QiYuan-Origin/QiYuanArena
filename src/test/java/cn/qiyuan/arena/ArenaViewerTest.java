package cn.qiyuan.arena;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArenaViewerTest {
    @Test void onlyWatchingDistinguishesEmptyPureViewerAndParticipants(){
        UUID viewer=UUID.randomUUID();
        Room empty=new Room("empty",UUID.randomUUID(),false,new YamlConfiguration());
        assertFalse(Games.onlyWatching(empty,viewer));
        assertFalse(Games.onlyWatching(null,viewer));

        Room watched=new Room("watched",UUID.randomUUID(),false,new YamlConfiguration());
        watched.spectators.add(viewer);
        assertTrue(Games.onlyWatching(watched,viewer));
        assertFalse(Games.onlyWatching(watched,UUID.randomUUID()));

        UUID alive=UUID.randomUUID();
        UUID eliminated=UUID.randomUUID();
        watched.members.put(alive,0);
        watched.members.put(eliminated,1);
        watched.alive.add(alive);
        assertFalse(Games.onlyWatching(watched,alive));
        assertFalse(Games.onlyWatching(watched,eliminated));
    }

    @Test void onlyWatchingKeepsParticipantIdentityWhenSpectatorSetOverlaps(){
        UUID id=UUID.randomUUID();
        Room room=new Room("overlap",UUID.randomUUID(),false,new YamlConfiguration());
        room.members.put(id,0);
        room.spectators.add(id);
        room.alive.clear();

        // A dead/eliminated participant can be represented in spectators while
        // retaining membership. It must not be treated as a queue-only viewer.
        assertFalse(Games.onlyWatching(room,id));
    }

    @Test void spectatorInventoryHasExactly41DistinctSlots(){
        var slots=new HashSet<Integer>();
        for(int i=0;i<=40;i++){
            int display=SpectatorInventory.displaySlot(i);
            assertTrue(display>=0&&display<45&&slots.add(display));
        }
        assertEquals(0,SpectatorInventory.displaySlot(39));
        assertEquals(3,SpectatorInventory.displaySlot(36));
        assertEquals(4,SpectatorInventory.displaySlot(40));
        assertEquals(9,SpectatorInventory.displaySlot(9));
        assertEquals(36,SpectatorInventory.displaySlot(0));
        assertThrows(IllegalArgumentException.class,()->SpectatorInventory.displaySlot(41));
    }
    @Test void cameraInventoryUsesNativePlayerSlotsWithoutOverwritingCrafting(){
        Set<Integer> slots=new HashSet<>();
        for(int i=0;i<=40;i++){
            int raw=SpectatorInventory.nativeSlot(i);
            assertTrue(raw>=5&&raw<=45&&slots.add(raw));
            if(i<9)assertEquals(36+i,raw);
            else if(i<36)assertEquals(i,raw);
        }
        assertEquals(41,slots.size());
        assertEquals(5,SpectatorInventory.nativeSlot(39));
        assertEquals(6,SpectatorInventory.nativeSlot(38));
        assertEquals(7,SpectatorInventory.nativeSlot(37));
        assertEquals(8,SpectatorInventory.nativeSlot(36));
        assertEquals(45,SpectatorInventory.nativeSlot(40));
        assertThrows(IllegalArgumentException.class,()->SpectatorInventory.nativeSlot(-1));
        assertThrows(IllegalArgumentException.class,()->SpectatorInventory.nativeSlot(41));
    }
    @Test void spectatorsSeeOnlyActiveCompetitorsAndHealthIsForOpponents(){
        UUID a=UUID.randomUUID(), b=UUID.randomUUID(), c=UUID.randomUUID(),viewer=UUID.randomUUID();
        Room r=new Room("test",a,false,new YamlConfiguration());
        r.state=Room.State.PLAYING;
        r.members.put(a,0);r.members.put(b,1);r.members.put(c,0);
        r.alive.addAll(Set.of(a,b,c));r.spectators.add(viewer);
        assertTrue(SpectatorInventory.allowed(r,viewer,a));
        assertFalse(SpectatorInventory.allowed(r,a,b));
        assertFalse(SpectatorInventory.allowed(r,viewer,UUID.randomUUID()));
        assertTrue(PlateRules.enemy(r,a,b));assertFalse(PlateRules.enemy(r,a,c));
        assertFalse(PlateRules.enemy(r,viewer,b));assertFalse(PlateRules.enemy(r,a,viewer));
        r.alive.remove(b);assertFalse(PlateRules.enemy(r,a,b));assertFalse(SpectatorInventory.allowed(r,viewer,b));
        r.exited.add(c);assertFalse(SpectatorInventory.allowed(r,viewer,c));
        r.state=Room.State.RESETTING;assertFalse(SpectatorInventory.allowed(r,viewer,a));
    }
    @Test void cameraHelpMigratesOnlyTheShippedMessage()throws Exception{
        var defaults=ConfigTest.resource("messages.yml");
        var message=new YamlConfiguration();
        message.set("spectate-joined","&7已进入旁观，&b/spec inv [玩家] &7查看实时背包，&e/leave &7返回。");
        FilesConfig.merge(message,defaults);
        assertTrue(message.getString("spectate-joined","").contains("打开背包"));
        message.set("spectate-joined","服主自定义观战提示");
        FilesConfig.merge(message,defaults);
        assertEquals("服主自定义观战提示",message.getString("spectate-joined"));
    }
    @Test void elapsedAndHealth(){
        assertEquals("1 小时 1 分 1 秒",PlateRules.elapsed(3661));
        assertEquals("10 分 0 秒",PlateRules.elapsed(600));
        assertEquals(PlateRules.frame(0),PlateRules.frame(16));
        assertNotEquals(PlateRules.frame(0),PlateRules.frame(4));
        assertEquals(1,PlateRules.health(0.1));assertEquals(40,PlateRules.health(40));
        assertEquals("20 ♥",PlateRules.healthLine(PlateRules.health(20)));
        assertEquals("13 ♥",PlateRules.healthLine(PlateRules.health(12.4)));
        assertEquals(new PlateRules.HealthParts("15"," ♥"," +3"),PlateRules.healthParts(15,3));
        assertEquals(new PlateRules.HealthParts("20"," ♥",""),PlateRules.healthParts(20,0));
        assertEquals(List.of("Player","15 ♥"),PlateRules.nameplateLines("Player","",15,0));
        assertEquals(List.of("◴ 已加载了 12 秒","Player","20 ♥ +3"),
                PlateRules.nameplateLines("Player","◴ 已加载了 12 秒",20,3));
        assertEquals(List.of("Player"),PlateRules.nameplateLines("Player","",-1,0));
    }
    @Test void specialMigrationPreservesCustomLoreAndDeletion(){
        var page=new YamlConfiguration();page.set("decoration",true);page.set("name","&6&l特殊模式");
        page.set("lore",java.util.List.of("一","&8- &7不包括官方制作的特殊模式","三"));
        Studio.migrateSpecialButton(page);Studio.migrateSpecialButton(page);
        assertFalse(page.contains("decoration"));assertEquals(java.util.List.of("一","三"),page.getStringList("lore"));
        page.set("deleted",true);page.set("decoration",true);
        Studio.migrateSpecialButton(page);assertTrue(page.getBoolean("deleted")&&page.getBoolean("decoration"));
        assertTrue(Studio.border(49,54));assertFalse(Studio.border(38,54));
        assertEquals(26,java.util.stream.IntStream.range(0,54).filter(i->Studio.border(i,54)).count());
    }
    @Test void generalPlayersHaveTpsAndSpectatorAccessWithoutAdmin()throws Exception{
        var config=ConfigTest.resource("plugin.yml");
        assertTrue(config.getBoolean("permissions.arena.tabtps.default"));
        assertEquals("arena.tabtps",config.getString("commands.tabtps.permission"));
        assertTrue(config.getBoolean("permissions.arena.spectate.default"));
        assertEquals("op",config.getString("permissions.arena.admin.default"));
        assertEquals("spectate",Commands.route("spectate",new String[]{"inv","user"})[0]);
    }
}

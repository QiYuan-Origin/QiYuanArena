package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BedWarsHudTest {
    private final UUID red=UUID.randomUUID(),blue=UUID.randomUUID();
    private final Text text=new Text(null);

    private Room room(String kit,int mode){
        Room room=new Room("bed",red,mode==1,new YamlConfiguration());
        room.matchMode=mode;room.kit=room.matchKey=kit;room.map="bd01";
        room.members.put(red,0);room.members.put(blue,1);
        room.alive.addAll(room.members.keySet());
        room.state=Room.State.PLAYING;
        return room;
    }

    @Test void pendingRespawnSurvivesBedLossAndFinalEliminationPersistsThroughSettlement()throws Exception{
        var config=ConfigTest.resource("config.yml");
        for(String kit:List.of(BedWars.KIT,BedWars.ITEMS)){
            Room r=room(kit,0);
            assertEquals("&a有床 &f存活",Hud.bedHud(r,config).red().value());
            r.alive.remove(red);r.respawns.put(red,3);
            assertEquals("&a有床 &e复活 3s",Hud.bedHud(r,config).red().value());
            r.brokenBeds.add(0);r.respawns.put(red,1);
            assertEquals("&c床破 &e复活 1s",Hud.bedHud(r,config).red().value());
            r.respawns.put(red,-1);
            assertEquals("&c床破 &e复活中",Hud.bedHud(r,config).red().value());
            r.respawns.remove(red);r.alive.add(red);
            assertEquals("&c床破 &f存活",Hud.bedHud(r,config).red().value());
            r.alive.remove(red);
            assertEquals("&c床破 &7已淘汰",Hud.bedHud(r,config).red().value());
            r.alive.remove(blue);r.respawns.put(blue,2);r.state=Room.State.RESETTING;
            assertEquals("&c床破 &7已淘汰",Hud.bedHud(r,config).red().value());
            assertEquals("&a有床 &7回合结束",Hud.bedHud(r,config).blue().value());
            r.members.remove(blue);
            assertEquals("&a有床 &7已离场",Hud.bedHud(r,config).blue().value());
        }
    }

    @Test void spectatorSeesBothTeamsAndFightersSeeTheirOwnLifeAndKills()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var r=room(BedWars.ITEMS,1);
        r.brokenBeds.add(1);r.alive.remove(red);r.respawns.put(red,2);
        var hud=Hud.bedHud(r,config);
        for(int team=-1;team<=1;team++){
            Map<String,Object> values=new HashMap<>(Map.of("time","01:02","kills",4,
                    "team",team<0?"观战":Room.teamName(team)));
            String key=hud.bossKey(team,values);
            String template=config.getString(key);
            assertNotNull(template);
            String raw=PlainTextComponentSerializer.plainText().serialize(text.render(template,values));
            assertFalse(raw.contains("{")||raw.contains("&"),raw);
            assertTrue(raw.contains("01:02"),raw);
            if(team<0){
                assertTrue(raw.contains("观战")&&raw.contains("红队 有床 复活 2s")&&raw.contains("蓝队 床破 存活"),raw);
                assertFalse(raw.contains("击杀"),raw);
            }else{
                assertTrue(raw.contains(team==0?"红队 有床 复活 2s":"蓝队 床破 存活"),raw);
                assertTrue(raw.contains("击杀 4"),raw);
            }
        }
    }

    @Test void onlyActiveBedRoundsUseBedFieldsAndStudioKeepsVariableScopesSeparate()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var r=room(BedWars.KIT,0);
        for(var state:List.of(Room.State.WAITING,Room.State.COUNTDOWN,Room.State.COPYING)){
            r.state=state;assertNull(Hud.bedHud(r,config));
        }
        r.state=Room.State.PLAYING;r.preparation=new RoundReady();
        assertNull(Hud.bedHud(r,config));
        r.preparation=null;r.matchKey=r.kit="sword";
        r.brokenBeds.add(0);r.respawns.put(blue,1);
        assertNull(Hud.bedHud(r,config));
        var studio=new YamlConfiguration();
        studio.set("hud.top-bedwars",config.getString("hud.top-bedwars"));
        studio.set("hud.top-bedwars-spectator",config.getString("hud.top-bedwars-spectator"));
        assertDoesNotThrow(()->Hud.validateStudio(studio));
        studio.set("hud.top","{bed}");
        assertThrows(IllegalArgumentException.class,()->Hud.validateStudio(studio));
        studio.set("hud.top",null);studio.set("hud.top-bedwars-spectator","{life}");
        assertThrows(IllegalArgumentException.class,()->Hud.validateStudio(studio));
    }

    @Test void existingTeamTemplateAndOwnerLabelsRenderThroughTheNormalTextPipeline()throws Exception{
        var config=new YamlConfiguration();
        config.set("hud.bedwars.respawn","&e{seconds} 秒后复活");
        config.set("hud.scoreboard.team","{color}{team} &8· {value}");
        FilesConfig.merge(config,ConfigTest.resource("config.yml"));
        var r=room(BedWars.KIT,1);
        r.alive.remove(blue);r.respawns.put(blue,2);
        var side=Hud.bedHud(r,config).blue();
        var team=text.render(config.getString("hud.scoreboard.team"),Map.of(
                "color",Room.color(1),"team",Hud.sidebarTeam(r,1),"value",side.value()));
        assertEquals("蓝队 · 有床 2 秒后复活",PlainTextComponentSerializer.plainText().serialize(team));
        for(String key:List.of("intact","broken","alive","respawn","returning","pending","eliminated","departed"))
            assertTrue(config.isString("hud.bedwars."+key),key);
    }
}

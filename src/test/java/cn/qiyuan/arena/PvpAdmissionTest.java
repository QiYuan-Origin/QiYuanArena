package cn.qiyuan.arena;

import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PvpAdmissionTest {
    @Test void gameplayIsIndependentAndUhcQueueUsesItsOwnDefault() throws Exception{
        var config=ConfigTest.resource("config.yml");
        var custom=PvpRules.defaults().withStartFood(7).withCrafting(false).withPlacing(false)
                .withMining(false).withMomentum(false).withShieldMs(5).withCrystals(false);
        assertEquals(7,custom.startFood());
        assertFalse(custom.crafting()||custom.placing()||custom.mining());
        assertFalse(custom.withPlacing(true).mining());
        assertFalse(custom.withMining(true).placing());
        assertEquals(0,custom.withStartFood(-1).startFood());
        assertEquals(20,custom.withStartFood(42).startFood());
        for(int mode:List.of(1,2,4)){
            assertSame(custom,PvpRules.select(mode,"uhc",config,custom));
            assertTrue(PvpRules.select(mode,"uhc",config,null).crafting());
        }
        assertFalse(PvpRules.select(0,"uhc",config,PvpRules.defaults()).crafting());
        assertTrue(PvpRules.select(0,"sword",config,custom).crafting());
        config.set("pvp.uhc-match-crafting",true);
        assertTrue(PvpRules.select(0,"uhc",config,null).crafting());
        var lines=String.join(" ",PvpInvitation.lines(ConfigTest.resource("messages.yml"),"uhc",custom));
        assertFalse(lines.contains("{"));
        assertTrue(lines.contains("7/20"));
    }

    @Test void shippedMatchingProfileIsFrozenAndIncludesBoundedShieldCompensation()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var profile=PvpRules.read(config);
        assertEquals(PvpRules.defaults(),profile);
        assertEquals(20,profile.startSaturation());
        assertEquals(0,profile.playerDropChance());
        assertTrue(profile.crystals()&&profile.kb().sync()&&profile.positions()&&profile.arrows()
                &&profile.shields()&&profile.items()&&profile.momentum());
        assertEquals(100,profile.shieldMs());
        assertEquals(0,profile.rewindMs());assertEquals(0,profile.totemMs());
        assertEquals(0,profile.pearlRadius());assertEquals(0,profile.windRadius());
        var custom=profile.withCrystals(false).withPositions(false).withArrows(false)
                .withTotemMs(75).withRewindMs(100).withShieldMs(50).withMomentum(false);
        assertSame(custom,PvpRules.select(1,config,custom));
        assertSame(custom,PvpRules.select(2,config,custom));
        assertEquals(profile,PvpRules.select(3,config,custom));
        assertSame(custom,PvpRules.select(4,config,custom));
        for(int mode:List.of(-1,0))assertEquals(profile,PvpRules.select(mode,config,custom));
        config.set("pvp.shield-ms",25);
        assertEquals(25,PvpRules.select(0,config,custom).shieldMs());
        assertEquals(100,profile.shieldMs());
        assertEquals(50,PvpRules.select(1,config,custom).shieldMs());
    }
    @Test void preservationAcrossDuelChoiceAndInvitation(){
        var from=UUID.randomUUID();var to=UUID.randomUUID();
        var base=new ArenaLobby.Choice(1,"","",null,false);
        var custom=PvpRules.defaults().withWindRadius(.3).withPearlRadius(.15).withRewindMs(50)
                .withItems(false).withTotemMs(125).withKb(new PvpRules.Kb(PvpRules.KbMode.CUSTOM,false,110,105,80,75));
        var choice=base.pvp(custom).kit("vanilla").target(to).map("c01").wins(5).free(true).bounce(false).splash(false);
        var sent=new ArenaLobby.Invitation(from,List.of(to),choice,ArenaLobby.Request.DUEL,9000L,UUID.randomUUID(),null);
        assertSame(custom,sent.choice().pvp());
        assertEquals(5,sent.choice().wins());
        assertEquals("c01",sent.choice().map());
        assertSame(custom,choice.kit("spearmace").pvp());
        assertNotEquals(choice.pvp(custom.withWindRadius(0)).pvp(),sent.choice().pvp());
        assertEquals(PvpRules.defaults(),base.pvp());
        assertFalse(ArenaLobby.responseCommand("accept","settings",false,true));
        assertTrue(ArenaLobby.responseCommand("accept","settings",true,true));
    }
    @Test void presetAndInvalidInputBoundaries(){
        var p=PvpRules.defaults().withRewindMs(200).withTotemMs(-1).withShields(false).withShieldMs(125)
                .withPearlRadius(1.0).withWindRadius(Double.NaN);
        assertEquals(150,p.rewindMs());assertEquals(0,p.totemMs());assertEquals(0,p.shieldMs());
        assertEquals(.5,p.pearlRadius());assertEquals(0,p.windRadius());
        var k=new PvpRules.Kb(PvpRules.KbMode.CUSTOM,true,-20,250,31,125);
        assertEquals(0,k.horizontal());assertEquals(200,k.vertical());
        assertEquals(31,k.sprint());assertEquals(125,k.air());
        assertFalse(PvpRules.Kb.preset(PvpRules.KbMode.VANILLA).sync());
        assertEquals(80,PvpRules.Kb.preset(PvpRules.KbMode.LOW).horizontal());
        assertEquals(110,PvpRules.Kb.preset(PvpRules.KbMode.HIGH).vertical());
        var config=new YamlConfiguration();
        config.set("pvp.kb.mode","invalid");
        assertThrows(IllegalArgumentException.class,()->PvpRules.read(config));
    }
    @Test void onlyActiveParticipantsAreEnrolled(){
        UUID id=UUID.randomUUID();
        var r=new Room("test",id,false,new YamlConfiguration());
        r.members.put(id,0);r.alive.add(id);
        for(var state:Room.State.values()){
            r.state=state;
            for(int mode=-1;mode<=5;mode++){
                r.matchMode=mode;
                assertEquals(state==Room.State.PLAYING&&(mode>=0&&mode<=2||mode==4),PvpEngine.enrolled(r,id));
            }
        }
        r.matchMode=1;r.state=Room.State.PLAYING;
        r.spectators.add(id);assertFalse(PvpEngine.enrolled(r,id));r.spectators.clear();
        r.exited.add(id);assertFalse(PvpEngine.enrolled(r,id));r.exited.clear();
        r.alive.clear();assertFalse(PvpEngine.enrolled(r,id));
        assertFalse(PvpEngine.scope(null));
    }
    @Test void ownerMigrationAndHoverValuesAreAccurate()throws Exception{
        var owner=new YamlConfiguration();
        owner.set("config_version",9);owner.set("pvp.kb.mode","CUSTOM");owner.set("pvp.kb.horizontal",135);
        owner.set("pvp.shield-ms",50);owner.set("prefix","unchanged");
        FilesConfig.merge(owner,ConfigTest.resource("config.yml"));
        var r=PvpRules.read(owner).withTotemMs(75).withWindRadius(.25);
        assertEquals("unchanged",owner.getString("prefix"));assertEquals(135,r.kb().horizontal());
        var msg=new YamlConfiguration();msg.set("help-challenge","自定义");
        FilesConfig.merge(msg,ConfigTest.resource("messages.yml"));
        assertEquals("自定义",msg.getString("help-challenge"));
        var lines=PvpInvitation.lines(msg,"spearmace",r);
        assertFalse(lines.stream().anyMatch(line->line.contains("{")||line.contains("null")));
        String rendered=String.join(" ",lines);
        for(String expected:List.of("135%","自定义","50 ms","75 ms","+0.25 格","开启","关闭","矛锤动量重置"))
            assertTrue(rendered.contains(expected),rendered);
        assertEquals(lines.size()-1,PvpInvitation.lines(msg,"axe",r).size());
    }
}

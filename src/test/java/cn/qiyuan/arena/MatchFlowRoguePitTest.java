package cn.qiyuan.arena;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MatchFlowRoguePitTest {
    private static final String DRAFT="rogue-draft", PIT="kakeng";

    private static Room match(String kit,int mode,boolean duo){
        var room=new Room("test",UUID.randomUUID(),mode!=0,new YamlConfiguration());
        room.matchMode=mode;
        room.matchKey=kit;
        room.kit=kit;
        room.duo=duo;
        room.teamSize=duo?2:1;
        room.anyMap=true;
        room.members.put(room.host,0);
        room.members.put(UUID.randomUUID(),1);
        if(duo){
            room.members.put(UUID.randomUUID(),0);
            room.members.put(UUID.randomUUID(),1);
        }
        return room;
    }

    @Test void fixedModesSupportPublicAndPrivateMatchesWithoutMixingTeamSizes(){
        assertThrows(IllegalArgumentException.class,()->MatchFlow.key("rogue"));
        for(String kit:List.of(DRAFT,PIT)){
            assertEquals(kit,MatchFlow.key(kit.toUpperCase(java.util.Locale.ROOT)));
            assertEquals("arena.duel."+kit,MatchFlow.queuePermission(kit));
            assertTrue(MatchFlow.supportsDuo(kit));
            assertFalse(MatchFlow.supports(3,kit));
            assertFalse(MatchFlow.supports(4,kit));
            for(int mode:List.of(0,1,2)){
                assertTrue(MatchFlow.supports(mode,kit));
                assertFalse(MatchFlow.supportsFree(mode,kit));
                var room=match(kit,mode,false);
                assertFalse(LegacyKits.active(room));
                assertFalse(MatchFlow.isNonFlashDuel(room));
            }
            Room solo=match(kit,0,false),duo=match(kit,0,true);
            for(Room r:List.of(solo,duo)){
                r.state=Room.State.PLAYING;
                r.alive.addAll(r.members.keySet());
                r.spectators.add(UUID.randomUUID());
            }
            var activity=MatchFlow.activity(List.of(solo,duo),Map.of(kit,Set.of(UUID.randomUUID()),
                    "duo:"+kit,Set.of(UUID.randomUUID(),UUID.randomUUID())),id->true);
            assertEquals(new MatchFlow.Counts(2,1),activity.counts(List.of(kit)));
            assertEquals(new MatchFlow.Counts(4,2),activity.counts(List.of("duo:"+kit)));
        }
        assertTrue(MatchFlow.isNonFlashDuel(match("axe",1,false)));
    }

    @Test void staleOverridesCannotAlterVictoryOrPublicRules(){
        var config=new YamlConfiguration();
        var presets=new YamlConfiguration();
        var kits=new YamlConfiguration();
        config.set("duels.rounds-to-win",7);
        presets.set("presets.mace_m01.rounds",8);
        for(String kit:List.of(DRAFT,PIT)){
            boolean pit=kit.equals(PIT);
            int target=pit?1:9;
            config.set("duels.kit-rounds-to-win."+kit,3);
            kits.set("admin-rounds-to-win."+kit,99);
            assertEquals(target,MatchFlow.defaultWins(config,kit));
            assertEquals(target,MatchFlow.kitWins(config,kits,kit));
            for(boolean duo:List.of(false,true)){
                kits.set("admin-map-type."+kit+(duo?".duo":".solo"),"FLOOR");
                var room=match(kit,0,duo);
                room.draftPool=RogueCards.Pool.GEAR;
                room.pit=pit?new PitMap(20,20,20):null;
                room.pvp=PvpRules.defaults().withPlacing(!pit).withMining(!pit).withPlayerDropChance(97);
                MatchFlow.assignMatchMap(room,pit?PIT:duo?"m01":"r06",config,presets,kits);
                assertEquals(target,room.roundsToWin);
                assertEquals(AdminKitDraft.Pool.DEFAULT,room.queuePool);
                assertEquals(pit,room.build);
                assertEquals(pit,room.placingAllowed());
                assertEquals(pit,room.miningAllowed());
                if(pit)assertEquals(new PitMap(70,96,70),room.pit);
                else{
                    assertEquals(RogueCards.Pool.FULL,room.draftPool);
                    assertEquals(0,room.pvp.playerDropChance());
                }
                MatchFlow.applyWinTarget(room,25);
                assertEquals(target,room.roundsToWin);
                room.wins.put(0,target-1);
                assertFalse(Games.matchComplete(room,OptionalInt.of(0)));
                assertFalse(Games.matchComplete(room,OptionalInt.empty()));
                room.wins.put(0,target);
                for(int enemy:List.of(0,target-1)){
                    room.wins.put(1,enemy);
                    assertTrue(Games.matchComplete(room,OptionalInt.of(0)));
                }
            }
        }
    }

    @Test void pitOnlyAcceptsItsOwnGeneratorAndBothTeamSides(){
        var flow=new MatchFlow(null);
        var config=new YamlConfiguration();
        var presets=new YamlConfiguration();
        assertEquals(PIT,MatchFlow.mapGroup(PIT));
        for(boolean team:List.of(false,true)){
            assertNull(MatchFlow.poolFor(PIT,team,null));
            assertEquals(List.of(PIT),flow.maps(PIT,team));
            assertTrue(flow.mapAvailable(null,PIT,PIT));
            assertDoesNotThrow(()->flow.validateMapChoice(null,PIT,PIT,team));
            for(String category:List.of("large","medium","small"))
                assertTrue(flow.selectableMaps(PIT,category,team).isEmpty());
            var room=match(PIT,team?2:1,false);
            room.pit=new PitMap(88,110,42);
            MatchFlow.assignMap(room,PIT,config,presets);
            assertTrue(room.preset.isEmpty());
            assertNull(Games.largeMode(room));
            config.set("kakeng.x",50);
            MatchFlow.rotateRound(room,List.of(PIT));
            assertEquals(new PitMap(88,110,42),room.pit);
            assertEquals(1,room.roundsToWin);
            for(String other:List.of("r06","m01","c01","bd01",OverworldMap.floorIds().getFirst())){
                assertFalse(flow.mapAvailable(null,PIT,other));
                assertThrows(IllegalArgumentException.class,()->MatchFlow.rotateRound(room,List.of(other)));
                assertEquals(PIT,room.map);
            }
            room.partySplit=PartySplit.initial(List.copyOf(room.members.keySet())).toggleFfa();
            assertThrows(IllegalArgumentException.class,()->MatchFlow.assignMap(room,PIT,config,presets));
        }
        for(String other:List.of("sword","legacy","vanilla",DRAFT,BedWars.KIT)){
            assertFalse(flow.mapAvailable(null,other,PIT));
            assertThrows(IllegalArgumentException.class,()->MatchFlow.assignMap(match(other,1,false),PIT,config,presets));
        }
    }

    @Test void privateDraftKeepsEachInvitationsPoolAndMapGroupOnRotation(){
        var config=new YamlConfiguration();
        var presets=new YamlConfiguration();
        assertNull(MatchFlow.poolFor(DRAFT,false,true));
        assertEquals(Games.LargeMode.MACE,MatchFlow.poolFor(DRAFT,true,false));
        for(var pool:RogueCards.Pool.values())for(int mode:List.of(1,2)){
            var room=match(DRAFT,mode,false);
            room.draftPool=pool;
            MatchFlow.assignMap(room,mode==1?"r06":"m01",config,presets);
            MatchFlow.applyWinTarget(room,3);
            MatchFlow.rotateRound(room,List.of(mode==1?"r09":"m02"));
            assertSame(pool,room.draftPool);
            assertEquals(9,room.roundsToWin);
            assertFalse(room.build);
            assertFalse(room.miningAllowed());
            assertFalse(room.placingAllowed());
            for(String id:List.of("bd01",OverworldMap.floorIds().getFirst(),PIT,"c01",mode==1?"m01":"r06"))
                assertThrows(IllegalArgumentException.class,()->MatchFlow.rotateRound(room,List.of(id)));
        }
    }
}

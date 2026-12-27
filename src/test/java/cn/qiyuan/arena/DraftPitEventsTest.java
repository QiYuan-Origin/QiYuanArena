package cn.qiyuan.arena;

import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class DraftPitEventsTest {
    private static Room room(String key){
        Room room=new Room("match",UUID.randomUUID(),false,new YamlConfiguration());
        room.matchMode=0;
        room.matchKey=key;
        room.state=Room.State.PLAYING;
        return room;
    }

    @Test void terrainRulesAreLocalAndOverrideStaleInvitations(){
        Room pit=room("kakeng"),draft=room("rogue-draft"),regular=room("sword");
        pit.pvp=regular.pvp=PvpRules.defaults().withMining(false).withPlacing(false);
        draft.pvp=PvpRules.defaults().withMining(true).withPlacing(true).withCrafting(true);
        assertFalse(Events.miningBlocked(pit));
        assertFalse(Events.placingBlocked(pit));
        assertTrue(Events.miningBlocked(regular));
        assertTrue(Events.placingBlocked(regular));
        assertTrue(Events.miningBlocked(draft));
        assertTrue(Events.placingBlocked(draft));
        assertTrue(Events.craftingBlocked(draft));
    }

    @Test void sixBedrockFacesExcludeEvenPartialBodyOverlaps(){
        ArenaBounds area=new PitMap(71,95,42).bounds();
        double left=area.centerX()-area.radiusX(),right=area.centerX()+area.radiusX();
        double front=area.centerZ()-area.radiusZ(),back=area.centerZ()+area.radiusZ();
        double bottom=area.buildMinY(),top=area.buildMaxY()+1D;
        var low=new BoundingBox(left,bottom,front,left+.6,bottom+1.8,front+.6);
        var high=new BoundingBox(right-.6,top-.6,back-.6,right,top,back);
        assertTrue(Events.pitContains(area,low));
        assertTrue(Events.pitContains(area,high));
        assertFalse(Events.pitContains(area,low.clone().shift(-.01,0,0)));
        assertFalse(Events.pitContains(area,low.clone().shift(0,-.01,0)));
        assertFalse(Events.pitContains(area,low.clone().shift(0,0,-.01)));
        assertFalse(Events.pitContains(area,high.clone().shift(.01,0,0)));
        assertFalse(Events.pitContains(area,high.clone().shift(0,.01,0)));
        assertFalse(Events.pitContains(area,high.clone().shift(0,0,.01)));
    }

    @Test void dropActionsAndMenuClicksDoNotConfuseInventoryRearrangement(){
        for(ClickType click:ClickType.values()){
            assertEquals(click==ClickType.LEFT||click==ClickType.RIGHT,Events.drawClick(click),click.name());
        }
        for(InventoryAction action:InventoryAction.values()){
            assertEquals(action.name().startsWith("DROP_"),Events.dropAction(action),action.name());
        }
    }

    @Test void drawPhaseAdmitsEliminatedMembersButNeverExternalSpectators(){
        Room room=room("rogue-draft");
        UUID survivor=room.host,eliminated=UUID.randomUUID(),viewer=UUID.randomUUID();
        room.members.put(survivor,0);
        room.members.put(eliminated,1);
        room.alive.add(survivor);
        room.spectators.add(viewer);
        room.rogue=new RogueDraft(new RogueCards(null),RogueCards.Pool.GEAR);
        room.state=Room.State.RESETTING;
        assertFalse(Events.choosing(room,eliminated));
        room.rogue.begin(room);
        assertTrue(Events.choosing(room,survivor));
        assertTrue(Events.choosing(room,eliminated));
        assertTrue(Events.skipRespawnSpectator(room,eliminated));
        assertFalse(Events.choosing(room,viewer));
        assertFalse(Events.choosing(room,UUID.randomUUID()));
        room.exited.add(eliminated);
        assertFalse(Events.choosing(room,eliminated));
        room.rogue.cancel();
        assertFalse(Events.choosing(room,survivor));
    }

    @Test void personalFlashAndDelayedRespawnsStayOutOfBothNewLoadouts(){
        UUID red=UUID.randomUUID(),blue=UUID.randomUUID();
        for(String key:new String[]{"kakeng","rogue-draft","sword"}){
            Room match=room(key);
            match.members.put(red,0);
            match.members.put(blue,1);
            match.alive.add(red);
            match.alive.add(blue);
            boolean sealed=!"sword".equals(key);
            assertEquals(sealed,FlashRuntime.isolatedLoadout(match));
            assertEquals(!sealed,FlashRuntime.personalFlashCanDamage(match,red,match,blue));
            assertEquals(sealed,Events.skipRespawnSpectator(match,red));
            match.alive.remove(red);
            assertFalse(Events.skipRespawnSpectator(match,red));
            match.state=Room.State.COPYING;
            assertEquals(sealed,Events.skipRespawnSpectator(match,red));
        }
    }
}

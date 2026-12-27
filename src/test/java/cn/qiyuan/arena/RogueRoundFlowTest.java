package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RogueRoundFlowTest {
    private final Room room=new Room("test",UUID.randomUUID(),false,new YamlConfiguration());
    private final UUID first=room.host, second=UUID.randomUUID(), viewer=UUID.randomUUID();
    private final RogueDraft draft=new RogueDraft(new RogueCards(null),RogueCards.Pool.FULL);

    RogueRoundFlowTest(){
        room.rogue=draft;
        room.matchKey=Loadouts.ROGUE;
        room.matchMode=0;
        room.members.put(first,0);
        room.members.put(second,1);
        room.spectators.add(viewer);
        room.state=Room.State.RESETTING;
        room.generation=4;
        room.round=2;
    }

    @Test void firstRoundIsWoodAxeOnlyAndSubsequentMapsDraftBeforePreparation(){
        room.round=1;
        assertFalse(Games.needsDraft(room));
        room.round=2;
        assertTrue(Games.needsDraft(room));
        room.state=Room.State.COPYING;
        draft.begin(room);
        assertFalse(draft.choosing());
        room.state=Room.State.RESETTING;
        draft.begin(room);
        assertTrue(draft.choosing());
        assertFalse(room.preparing());
        assertTrue(draft.offer(viewer).isEmpty());
        assertEquals(3,draft.offer(first).size());
        var hand=draft.offer(first);
        draft.begin(room);
        assertSame(hand,draft.offer(first));
        assertFalse(draft.choose(room,3,first,hand.getFirst()));
        assertFalse(draft.choose(room,4,second,hand.getFirst()));
        assertTrue(draft.choose(room,4,first,hand.getFirst()));
        assertFalse(draft.choose(room,4,first,hand.getLast()));
    }

    @Test void allPicksRevealedOnceAfterTimeoutIncludingTheRandomChoice(){
        draft.begin(room);
        var red=draft.offer(first).getFirst();
        var blue=draft.offer(second);
        var recipients=new ArrayList<UUID>();
        var chosen=new ArrayList<RogueCards.Card>();
        assertTrue(draft.choose(room,4,first,red));
        assertFalse(draft.resolve(room,false,(id,card)->fail("early reveal")));
        assertTrue(draft.resolve(room,true,(id,card)->{recipients.add(id);chosen.add(card);}));
        assertEquals(new ArrayList<>(room.members.keySet()),recipients);
        assertSame(red,chosen.get(recipients.indexOf(first)));
        assertTrue(blue.contains(chosen.get(recipients.indexOf(second))));
        assertFalse(draft.resolve(room,true,(id,card)->fail("duplicate reveal")));
        assertFalse(draft.choosing());
    }

    @Test void eligibilityUsesReturningFightersAndTheirActualAmmoEvenInUnevenTeams(){
        var ally=UUID.randomUUID();
        var absent=UUID.randomUUID();
        room.members.put(viewer,1);
        room.members.put(absent,1);
        room.exited.add(absent);
        room.members.put(ally,0);
        assertTrue(room.alive.isEmpty());
        assertEquals(new RogueCards.Round(true,1,false),draft.round(room,first));
        assertEquals(new RogueCards.Round(false,2,false),draft.round(room,second));
        var build=draft.growth(ally);
        var random=new java.util.Random(352);
        for(int i=0;i<160&&build.level("flame-bow")==0;i++){
            var hand=draft.cards.draw(build,RogueCards.Pool.FULL,draft.round(room,ally),random);
            var card=hand.stream().filter(c->c.id().equals("bow")||c.id().equals("flame-bow")).findFirst()
                    .orElseGet(()->hand.stream().filter(c->!c.id().equals("fire_aspect-sword")).findFirst().orElseThrow());
            draft.cards.apply(build,card);
        }
        assertTrue(build.canShoot());
        assertTrue(draft.round(room,second).fireThreat());
        assertFalse(draft.round(room,first).fireThreat());
        draft.cards.capture(build,java.util.Map.of());
        assertFalse(draft.round(room,second).fireThreat());
        for(int i=0;i<160&&build.level("fire_aspect-sword")==0;i++){
            var hand=draft.cards.draw(build,RogueCards.Pool.FULL,draft.round(room,ally),random);
            var card=hand.stream().filter(c->c.id().equals("fire_aspect-sword")).findFirst().orElse(hand.getFirst());
            draft.cards.apply(build,card);
        }
        draft.cards.capture(build,java.util.Map.of());
        assertTrue(draft.round(room,second).fireThreat());
        room.exited.add(ally);
        assertEquals(new RogueCards.Round(false,1,false),draft.round(room,second));
    }

    @Test void picksAndTimeoutUseOnlyTheFilteredHand(){
        draft.begin(room);
        var hand=draft.offer(first);
        var enemyHand=draft.offer(second);
        var fake=new RogueCards.Card("snowballs",org.bukkit.Material.SNOWBALL,"旧版",List.of());
        assertFalse(draft.choose(room,4,second,fake));
        assertTrue(draft.resolve(room,true,(id,pick)->{
            assertTrue((id.equals(first)?hand:enemyHand).contains(pick));
            assertFalse(java.util.Set.of("snowballs","unbreaking-armor","food","rod","bloodlust").contains(pick.id()));
        }));
        assertEquals(0,draft.growth(first).level("snowballs"));
    }

    @Test void leavingDuringDraftCannotBlockStartOrBeIncludedInChat(){
        draft.begin(room);
        draft.depart(second);
        room.members.remove(second);
        assertTrue(draft.choose(room,4,first,draft.offer(first).getFirst()));
        var shown=new ArrayList<UUID>();
        assertTrue(draft.resolve(room,false,(id,card)->shown.add(id)));
        assertEquals(List.of(first),shown);
    }

    @Test void disablingNaturalHealingIsLocalToDraftAndUhc(){
        assertTrue(Games.disableNaturalHealing(room));
        room.rogue=null;
        for(String kit:List.of("sword","kakeng","legacy","uhc","legacy-uhc")){
            room.matchKey=kit;
            assertEquals(kit.endsWith("uhc"),Games.disableNaturalHealing(room));
            assertFalse(Games.needsDraft(room));
        }
    }

    @Test void migrateOldChestOptionsWithoutOverwritingCustomTitleOrMessages()throws Exception{
        var menu=ConfigTest.resource("menus/main.yml");
        var old=new YamlConfiguration();
        old.set("titles.rogue-draw","已到达第 {round} 轮");
        old.set("rogue-draw.slots",List.of(2,2,2));
        old.set("rogue-draw.status-slot",800);
        FilesConfig.merge(old,menu);
        assertFalse(old.contains("rogue-draw.slots"));
        assertFalse(old.contains("rogue-draw.status-slot"));
        assertEquals("已到达第 {round} 轮",old.getString("rogue-draw.dialog-title"));
        assertTrue(old.getString("rogue-draw.dialog-hint","").contains("{seconds}"));
        assertFalse(old.getString("rogue-draw.dialog-exit","").isBlank());
        var messages=ConfigTest.resource("messages.yml");
        String reveal=messages.getString("rogue-chosen","");
        assertTrue(reveal.contains("{player}")&&reveal.contains("{card}"));
        var custom=new YamlConfiguration();
        custom.set("rogue-chosen","{player} → {card}");
        FilesConfig.merge(custom,messages);
        assertEquals("{player} → {card}",custom.getString("rogue-chosen"));
    }
}

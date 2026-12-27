package cn.qiyuan.arena;

import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArenaRoundOptionsTest {
    @Test void floorBelongsOnlyToThePlayerWhoseIssuedKitLackedRations(){
        UUID sword=UUID.randomUUID(),fed=UUID.randomUUID();
        var room=new Room("r",sword,false,new YamlConfiguration());
        room.state=Room.State.PLAYING;
        room.alive.addAll(java.util.List.of(sword,fed));
        room.foodless.add(sword);
        assertEquals(8,Games.minimumFood(room,sword,4));
        assertEquals(0,Games.minimumFood(room,sword,0));
        assertEquals(0,Games.minimumFood(room,fed,4));
        // Dropping or eating the last item never changes this round's record.
        room.alive.remove(fed);room.alive.add(fed);
        assertEquals(0,Games.minimumFood(room,fed,4));
        room.alive.remove(sword);
        assertEquals(0,Games.minimumFood(room,sword,4));
        room.alive.add(sword);
        room.state=Room.State.RESETTING;
        assertEquals(0,Games.minimumFood(room,sword,4));
        room.foodless.clear();room.state=Room.State.PLAYING;
        assertEquals(0,Games.minimumFood(room,sword,4));
    }
    @Test void nativeAndCustomFoodRequireUsablePositiveNutrition(){
        assertTrue(KitItems.restoresHunger(Material.GOLDEN_APPLE,false,true,4));
        assertTrue(KitItems.restoresHunger(Material.PLAYER_HEAD,false,true,4));
        assertFalse(KitItems.restoresHunger(Material.POTION,true,true,0));
        assertFalse(KitItems.restoresHunger(Material.APPLE,true,false,4));
        assertFalse(KitItems.restoresHunger(Material.CAKE,false,false,0));
        assertTrue(KitItems.restoresHunger(Material.CAKE,true,false,0));
        assertFalse(KitItems.hasFood(new org.bukkit.inventory.ItemStack[41],true));
    }
    @Test void hungerFloorKeepsFourWholeBarsAndNeverCreditsPhantomFood(){
        assertEquals(8,Games.minimumFood(4));
        assertEquals(9,Games.minimumFood(4.5));
        assertEquals(0,Games.removableFood(8,1,8));
        assertEquals(1,Games.removableFood(9,3,8));
        assertEquals(3,Games.removableFood(15,3,8));
        assertEquals(0,Games.removableFood(6,3,8));
        assertEquals(3,Games.removableFood(3,3,0));
        for(int floor=0;floor<=20;floor++)for(int food=floor;food<=20;food++)for(int cost=0;cost<=20;cost++)
            assertEquals(Math.max(floor,food-cost),food-Games.removableFood(food,cost,floor));
    }
    @Test void optionsSurviveKitMapTargetAndLayoutChanges(){
        UUID id=UUID.randomUUID();
        var c=new ArenaLobby.Choice(1,"","",null,false,true,true,true);
        assertTrue(c.splash());
        var changed=c.splash(false).bounce(false).kit("vanilla").free(true).target(id).map("c01");
        assertFalse(changed.splash());assertEquals(Boolean.FALSE,changed.bounce());assertTrue(changed.direct());
        assertEquals(id,changed.target());assertEquals("c01",changed.kit("pot").map());
        assertTrue(changed.kit("sword").splash(true).splash());
    }
    @Test void fixedMapSelectionTravelsThroughDuelAndTeamSettings(){
        String map=new OverworldMap(64,"snowy_plains").id();
        var solo=new ArenaLobby.Choice(1,"sword",map,null,false);
        var updated=solo.kit("vanilla").free(true).pvp(PvpRules.defaults());
        assertEquals(map,updated.map());
        var monsters=new ArenaLobby.Choice(4,"smp",map,null,false);
        assertEquals(map,monsters.kit("vanilla").free(true).healthDisplay(false).map());
        var split=new ArenaLobby.Choice(2,"axe",map,null,false);
        assertEquals(map,split.healthDisplay(true).pvp(PvpRules.defaults()).map());
        assertEquals("",updated.map("").map());
    }
    @Test void publicChatPreservesTextLiterally(){
        var chat=Text.chat(Component.text("{player} : {message}"),Component.text("Alex"),Component.text("&c{player} <3"));
        assertEquals("Alex : &c{player} <3",PlainTextComponentSerializer.plainText().serialize(chat));
    }
    @Test void retiredFlashKitsAreUnavailableWhileStandardFlashAndVanillaMaceRemain(){
        String kit=Loadouts.flashKey("standard");
        assertEquals("standard",Loadouts.flashId(kit));
        assertEquals("arena.duel.flash",MatchFlow.permission(kit));
        assertTrue(MatchFlow.supports(0,kit));assertTrue(MatchFlow.supports(1,kit));assertTrue(MatchFlow.supports(2,kit));
        assertEquals("mace",MatchFlow.mapGroup(kit));
        assertEquals("arena.duel.mace",MatchFlow.permission("mace"));
        for(String retired:java.util.List.of("flash-arsenal","flash-mace")){
            assertFalse(Loadouts.known(retired));
            assertFalse(MatchFlow.supports(0,retired));assertFalse(MatchFlow.supports(1,retired));assertFalse(MatchFlow.supports(2,retired));
            assertThrows(IllegalArgumentException.class,()->MatchFlow.key(retired));
        }
    }
}

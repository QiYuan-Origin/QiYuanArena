package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.bukkit.entity.EntityType.*;

class FlashMonsterPlanTest {
    @Test void mixedSelectionIsFrozenAndInterleaved(){
        var counts=new HashMap<>(Map.of(ZOMBIE,3,STRAY,2,HUSK,1));
        var plan=new FlashMonsterPlan(counts,50);
        counts.clear();
        assertEquals(6,plan.total());
        assertEquals(List.of(ZOMBIE,HUSK,STRAY,ZOMBIE,STRAY,ZOMBIE),List.copyOf(plan.order()));
        assertThrows(UnsupportedOperationException.class,()->plan.counts().clear());
        assertEquals(54,FlashMonsterPlan.types().size());
        assertTrue(FlashMonsterPlan.types().containsAll(List.of(BEE,WOLF,CREEPER,WARDEN,ENDERMAN,WITHER,ZOGLIN,PARCHED)));
        assertEquals(FlashMonsterPlan.types().size(),FlashMonsterPlan.types().stream().map(FlashMonsterPlan::label).distinct().count());
    }
    @Test void dragonCannotBeSelectedOnEitherSideOrThroughOldCounts(){
        assertFalse(FlashMonsterPlan.types().contains(ENDER_DRAGON));
        assertEquals(WITCH,FlashMonsterPlan.types().get(Menus.PAGE_SIZE-1));
        assertEquals(WOLF,FlashMonsterPlan.types().get(Menus.PAGE_SIZE));
        var plan=new FlashMonsterPlan(Map.of(),0);
        for(boolean ally:List.of(true,false))
            assertThrows(IllegalArgumentException.class,()->ArenaLobby.adjustFlashMonsterCount(plan,ally,ENDER_DRAGON,1,1));
        assertThrows(IllegalArgumentException.class,()->new FlashMonsterPlan(Map.of(ENDER_DRAGON,1),0));
        for(var slot:ArenaLobby.MONSTER_SLOTS)assertTrue(FlashMonsterPlan.options(ENDER_DRAGON,slot).isEmpty());
    }
    @Test void bothPagesQueueEverySelectedMobIndependently(){
        var roster=FlashMonsterPlan.types();
        var plan=new FlashMonsterPlan(Map.of(),0);
        for(var type:roster){
            assertTrue(org.bukkit.entity.Mob.class.isAssignableFrom(type.getEntityClass()),type.name());
            plan=ArenaLobby.adjustFlashMonsterCount(plan,false,type,1,1);
            plan=ArenaLobby.adjustFlashMonsterCount(plan,true,type,1,2);
        }
        assertEquals(roster,List.copyOf(plan.order()));
        var allies=new ArrayList<>(roster);
        allies.addAll(roster);
        assertEquals(allies,List.copyOf(plan.side(true).order()));
        for(var type:roster)plan=ArenaLobby.adjustFlashMonsterCount(plan,false,type,-1,64);
        assertEquals(0,plan.side(false).total());
        assertEquals(allies,List.copyOf(plan.side(true).order()));
    }
    @Test void rejectInvalidCountsWeightsAndUnlistedTypes(){
        assertThrows(IllegalArgumentException.class,()->new FlashMonsterPlan(Map.of(COW,1),1));
        assertThrows(IllegalArgumentException.class,()->new FlashMonsterPlan(Map.of(ZOMBIE,-1),1));
        assertThrows(IllegalArgumentException.class,()->new FlashMonsterPlan(Map.of(ZOMBIE,2048,HUSK,1),0));
        assertThrows(IllegalArgumentException.class,()->new FlashMonsterPlan(Map.of(ZOMBIE,Integer.MAX_VALUE,HUSK,2),1));
        assertThrows(IllegalArgumentException.class,()->new FlashMonsterPlan(Map.of(),51));
        assertThrows(IllegalArgumentException.class,()->new FlashMonsterPlan(Map.of(),-1));
        assertEquals(2048,new FlashMonsterPlan(Map.of(HUSK,2048),0).order().size());
    }

    @Test void bothTeamsShareOneLimitAndKeepIndependentSettings(){
        var initial=new FlashMonsterPlan(Map.of(ZOMBIE,3,STRAY,2),17);
        var ally=initial.side(true)
                .withCount(HUSK,4)
                .withWeight(8)
                .withFlash(false)
                .toggle(DROWNED,EquipmentSlot.OFF_HAND,Material.NAUTILUS_SHELL);
        var updated=initial.withSide(true,ally);

        assertEquals(9,updated.total());
        assertEquals(5,updated.side(false).total());
        assertEquals(4,updated.side(true).total());
        assertEquals(17,updated.weight());
        assertEquals(8,updated.side(true).weight());
        assertTrue(updated.side(false).flash());
        assertFalse(updated.side(true).flash());
        assertTrue(updated.side(true).banned(DROWNED,EquipmentSlot.OFF_HAND,Material.NAUTILUS_SHELL));
        assertFalse(initial.side(true).banned(DROWNED,EquipmentSlot.OFF_HAND,Material.NAUTILUS_SHELL));
        assertEquals(List.of(ZOMBIE,STRAY,ZOMBIE,STRAY,ZOMBIE),List.copyOf(updated.order()));
        assertThrows(UnsupportedOperationException.class,()->updated.side(true).counts().clear());

        var fullEnemy=new FlashMonsterPlan(Map.of(ZOMBIE,2048),0);
        assertThrows(IllegalArgumentException.class,()->fullEnemy.withSide(true,
                fullEnemy.side(true).withCount(HUSK,1)));
        assertThrows(IllegalArgumentException.class,()->initial.side(true).withCount(HUSK,2049));
    }

    @Test void equipmentOptionsCoverVanillaAndFlashMonsterPools(){
        assertTrue(FlashMonsterPlan.options(PARCHED,EquipmentSlot.HAND).contains(Material.BOW));
        assertTrue(FlashMonsterPlan.options(PARCHED,EquipmentSlot.OFF_HAND).contains(Material.WIND_CHARGE));
        assertTrue(FlashMonsterPlan.options(ZOMBIE,EquipmentSlot.HEAD).contains(Material.GOLDEN_HELMET));
        assertTrue(FlashMonsterPlan.options(DROWNED,EquipmentSlot.HAND).contains(Material.TRIDENT));
        assertTrue(FlashMonsterPlan.options(DROWNED,EquipmentSlot.HAND).contains(Material.FISHING_ROD));
        assertEquals(List.of(Material.NAUTILUS_SHELL),
                FlashMonsterPlan.options(DROWNED,EquipmentSlot.OFF_HAND));
        assertTrue(FlashMonsterPlan.options(WITHER_SKELETON,EquipmentSlot.HAND).contains(Material.STONE_SWORD));
        assertTrue(FlashMonsterPlan.options(VINDICATOR,EquipmentSlot.HAND).contains(Material.IRON_AXE));
        assertTrue(FlashMonsterPlan.options(SKELETON,EquipmentSlot.HAND).containsAll(
                List.of(Material.BOW,Material.CROSSBOW,Material.DISPENSER,Material.NETHERITE_SPEAR)));
        assertTrue(FlashMonsterPlan.options(SKELETON,EquipmentSlot.OFF_HAND).containsAll(
                List.of(Material.WIND_CHARGE,Material.ENDER_PEARL,Material.TNT,
                        Material.FIRE_CHARGE,Material.ECHO_SHARD)));
        assertTrue(FlashMonsterPlan.options(PILLAGER,EquipmentSlot.HEAD).contains(Material.WHITE_BANNER));
        assertTrue(FlashMonsterPlan.options(PILLAGER,EquipmentSlot.HAND).contains(Material.CROSSBOW));
        assertTrue(FlashMonsterPlan.options(COW,EquipmentSlot.HAND).isEmpty());
        assertThrows(UnsupportedOperationException.class,()->
                FlashMonsterPlan.options(ZOMBIE,EquipmentSlot.HAND).clear());
    }

    @Test void togglingOnlyAllowsMaterialsInTheMonsterSlotPool(){
        var side=new FlashMonsterPlan(Map.of(),0).side(false);
        var enabled=side.toggle(SKELETON,EquipmentSlot.HAND,Material.BOW);
        assertTrue(enabled.banned(SKELETON,EquipmentSlot.HAND,Material.BOW));
        assertFalse(enabled.banned(STRAY,EquipmentSlot.HAND,Material.BOW));
        assertFalse(enabled.toggle(SKELETON,EquipmentSlot.HAND,Material.BOW)
                .banned(SKELETON,EquipmentSlot.HAND,Material.BOW));
        assertThrows(IllegalArgumentException.class,()->side.toggle(ZOMBIE,EquipmentSlot.OFF_HAND,Material.SHIELD));
    }

    @Test void onlyActualPlayersOccupyRosterSlots(){
        UUID leader=UUID.randomUUID();
        var room=new Room("challenge",leader,true,new YamlConfiguration());
        room.matchMode=4;
        room.members.put(leader,0);
        room.teamSize=1;
        room.monsters=new FlashMonsterPlan(Map.of(),0);
        assertEquals(0,room.displayCapacity(1));
        for(int count:List.of(1,32,FlashMonsterPlan.MAX_TOTAL)){
            room.monsters=new FlashMonsterPlan(Map.of(ZOMBIE,count),20);
            assertEquals(1,room.capacity());
            assertEquals(1,room.memberCapacity(0));
            assertEquals(0,room.teamCapacity(1));
            assertEquals(count,room.displayCapacity(1));
            assertEquals(Map.of(leader,0),room.members);
        }
    }
}

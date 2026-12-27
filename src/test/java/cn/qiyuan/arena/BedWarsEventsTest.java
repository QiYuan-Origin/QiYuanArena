package cn.qiyuan.arena;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BlockVector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BedWarsEventsTest {
    private final UUID actor=UUID.randomUUID();
    private final Map<BlockVector,Material> blocks=new HashMap<>();
    private final World world=(World)Proxy.newProxyInstance(World.class.getClassLoader(),new Class<?>[]{World.class},
            (proxy,method,args)->{
                if(method.getName().equals("getBlockAt"))return block((int)args[0],(int)args[1],(int)args[2]);
                throw new AssertionError(method);
            });
    private Block block(int x,int y,int z){
        var pos=new BlockVector(x,y,z);
        return (Block)Proxy.newProxyInstance(Block.class.getClassLoader(),new Class<?>[]{Block.class},
                (proxy,method,args)->switch(method.getName()){
                    case "getX"->x;
                    case "getY"->y;
                    case "getZ"->z;
                    case "getWorld"->world;
                    case "getType"->blocks.getOrDefault(pos,Material.AIR);
                    case "setType"->{assertEquals(false,args[1]);blocks.put(pos,(Material)args[0]);yield null;}
                    default->throw new AssertionError(method);
                });
    }
    private Room room(){
        var r=new Room("bd",actor,false,new YamlConfiguration());
        r.matchMode=0;
        r.state=Room.State.PLAYING;
        r.matchKey=BedWars.KIT;
        r.world=world;
        r.pvp=r.pvp.withPlacing(true).withMining(true).withCrafting(true);
        r.protection.put(actor,Long.MAX_VALUE);
        for(int x:new int[]{-24,-23,22,23})block(x,64,3).setType(x<0?Material.RED_BED:Material.BLUE_BED,false);
        return r;
    }

    @Test void eitherHalfEndsExactlyOneEnemyBedAndClearsRemainingHalf(){
        for(int x:new int[]{-24,-23,22,23}){
            var r=room();
            int team=x<0?0:1;
            Block b=block(x,64,3);
            assertFalse(BedWarsEvents.canMine(r,team,b));
            assertTrue(BedWarsEvents.canMine(r,1-team,b));
            assertTrue(BedWarsEvents.bedPresent(r,team));
            // No world change (e.g. a late cancellation) must not grant a bed kill.
            assertFalse(BedWarsEvents.commitBreak(r,0,b,team,actor));
            assertTrue(r.protection.containsKey(actor));
            b.setType(Material.AIR,false);
            assertFalse(BedWarsEvents.bedPresent(r,team),"death before the deferred callback");
            assertTrue(BedWarsEvents.commitBreak(r,0,b,team,actor));
            assertFalse(BedWarsEvents.commitBreak(r,0,b,team,actor));
            assertFalse(BedWars.bedAlive(r,team));
            assertFalse(r.protection.containsKey(actor));
            assertTrue(BedWarsEvents.bedPresent(r,1-team));
            assertEquals(Material.AIR,block(team==0?-24:23,64,3).getType());
            assertEquals(Material.AIR,block(team==0?-23:22,64,3).getType());
        }
    }
    @Test void lateCallbacksCannotTouchAnotherCopyOrGeneration(){
        var r=room();
        Block b=block(-23,64,3);
        b.setType(Material.AIR,false);
        var other=new BedWarsEventsTest().room();
        assertFalse(BedWarsEvents.commitBreak(other,0,b,0,actor));
        assertFalse(BedWarsEvents.commitBreak(r,1,b,0,actor));
        assertFalse(BedWarsEvents.commitBreak(r,0,b,1,actor));
        r.state=Room.State.RESETTING;
        assertFalse(BedWarsEvents.commitBreak(r,0,b,0,actor));
        assertTrue(other.brokenBeds.isEmpty());
        assertTrue(r.brokenBeds.isEmpty());
        assertEquals(Material.RED_BED,block(-24,64,3).getType());
    }
    @Test void acceptsOriginalDefenceOrRecordedWoolButNeverMapWoolOrForeignBlocks(){
        var r=room();
        r.matchKey=BedWars.ITEMS;
        Block wood=block(-24,63,3),stone=block(22,62,3),wool=block(0,65,3);
        wood.setType(Material.OAK_PLANKS,false);
        stone.setType(Material.END_STONE,false);
        wool.setType(Material.BLUE_WOOL,false);
        assertTrue(BedWarsEvents.canMine(r,0,wood));
        assertTrue(BedWarsEvents.canMine(r,0,stone));
        assertFalse(BedWarsEvents.canMine(r,0,wool));
        r.bedBlocks.add(new BlockVector(0,65,3));
        assertTrue(BedWarsEvents.canMine(r,0,wool));
        assertTrue(BedWarsEvents.canMine(r,1,wool));
        assertFalse(BedWarsEvents.canMine(r,1,new BedWarsEventsTest().block(0,65,3)));
        assertFalse(BedWarsEvents.canMine(r,-1,wool));
        r.pvp=r.pvp.withMining(false);
        assertFalse(BedWarsEvents.canMine(r,0,wool));
        assertFalse(BedWarsEvents.canMine(r,0,block(22,64,3)));
    }
    @Test void buildsTeamWoolOnlyInsideMapAndOutsideBothSpawnsAndBeds(){
        assertTrue(BedWarsEvents.placeable(1,Material.BLUE_WOOL,55,95,31));
        assertTrue(BedWarsEvents.placeable(0,Material.RED_WOOL,-56,62,-32));
        assertFalse(BedWarsEvents.placeable(1,Material.RED_WOOL,0,64,3));
        assertFalse(BedWarsEvents.placeable(0,Material.TNT,0,64,3));
        assertFalse(BedWarsEvents.placeable(0,Material.RED_WOOL,56,64,3));
        assertFalse(BedWarsEvents.placeable(0,Material.RED_WOOL,0,96,3));
        for(int x:new int[]{-24,-23,22,23})assertFalse(BedWarsEvents.placeable(0,Material.RED_WOOL,x,64,3));
        for(int center:new int[]{-31,30}){
            for(int x=center-1;x<=center+1;x++)for(int y=64;y<=66;y++)for(int z=2;z<=4;z++)
                assertFalse(BedWarsEvents.placeable(0,Material.RED_WOOL,x,y,z));
            assertTrue(BedWarsEvents.placeable(0,Material.RED_WOOL,center+2,64,3));
        }
    }
    @Test void cannotTurnRegeneratingKitsIntoCraftedResources(){
        var r=room();
        assertTrue(Events.craftingBlocked(r));
        r.matchKey=BedWars.ITEMS;
        assertTrue(Events.craftingBlocked(r));
        r.matchKey=LegacyKits.UHC;
        assertFalse(Events.craftingBlocked(r));
    }
}

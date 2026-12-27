package cn.qiyuan.arena;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class BedWarsItemsTest {
    @Test void handleAirAndBlockAfterReadyGuardBeforeVanillaUseIsBlocked()throws ReflectiveOperationException{
        var guard=RoundReady.Guard.class.getDeclaredMethod("use",PlayerInteractEvent.class).getAnnotation(EventHandler.class);
        var use=BedWarsItems.class.getDeclaredMethod("use",PlayerInteractEvent.class).getAnnotation(EventHandler.class);
        var block=Events.class.getDeclaredMethod("interact",PlayerInteractEvent.class).getAnnotation(EventHandler.class);
        assertTrue(guard.priority().getSlot()<use.priority().getSlot());
        assertTrue(use.priority().getSlot()<block.priority().getSlot());
        assertFalse(use.ignoreCancelled(),"A right-click on air already denies the block action");
    }

    @Test void reserveBeforeSpawnAndReleaseFailedAttempts(){
        var listener=new BedWarsItems(null);
        var owner=UUID.randomUUID();
        var charged=new AtomicInteger();
        assertFalse(listener.tryUse(owner,14,()->false));
        assertThrows(IllegalStateException.class,()->listener.tryUse(owner,14,()->{throw new IllegalStateException();}));
        assertTrue(listener.tryUse(owner,14,()->{
            assertFalse(listener.tryUse(owner,14,()->fail("A synchronous spawn callback must not use either hand")));
            charged.incrementAndGet();
            return true;
        }));
        assertFalse(listener.tryUse(owner,14,()->fail("Duplicate packet")));
        assertTrue(listener.tryUse(UUID.randomUUID(),14,()->true));
        assertEquals(1,charged.get());
        assertTrue(listener.tryUse(owner,19,()->true));
    }

    @Test void theOtherHandAndDuplicatePacketsCannotUseASecondItem(){
        assertTrue(BedWarsItems.ready(null,12));
        assertFalse(BedWarsItems.ready(12,12));
        assertFalse(BedWarsItems.ready(12,16));
        assertTrue(BedWarsItems.ready(12,17));
        assertFalse(BedWarsItems.ready(Integer.MAX_VALUE,Integer.MIN_VALUE));
        assertTrue(BedWarsItems.ready(Integer.MAX_VALUE,Integer.MIN_VALUE+4));
    }

    @Test void projectilesExpireWithTheirLivingOwnerAndOriginalRound(){
        UUID owner=UUID.randomUUID();
        Room room=new Room("bed",owner,false,new YamlConfiguration());
        room.matchKey=BedWars.ITEMS;room.map="bd01";room.matchMode=0;
        room.members.put(owner,0);room.alive.add(owner);
        room.generation=6;room.state=Room.State.PLAYING;
        assertTrue(BedWarsItems.current(room,6,owner));
        assertFalse(BedWarsItems.current(room,5,owner));
        assertFalse(BedWarsItems.current(room,6,UUID.randomUUID()));
        room.matchKey=BedWars.KIT;
        assertFalse(BedWarsItems.current(room,6,owner));
        room.matchKey=BedWars.ITEMS;
        room.preparation=new RoundReady();
        assertFalse(BedWarsItems.current(room,6,owner));
        room.preparation=null;room.settling=true;
        assertFalse(BedWarsItems.current(room,6,owner));
        room.settling=false;room.spectators.add(owner);
        assertFalse(BedWarsItems.current(room,6,owner));
        room.spectators.clear();room.exited.add(owner);
        assertFalse(BedWarsItems.current(room,6,owner));
        room.exited.clear();room.alive.remove(owner);
        assertFalse(BedWarsItems.current(room,6,owner));
        room.alive.add(owner);room.state=Room.State.RESETTING;
        assertFalse(BedWarsItems.current(room,6,owner));
    }

    @Test void noTntInBedsSpawnOrOutOfBuildRegion(){
        for(int x:List.of(-31,30,-24,-23,22,23))assertFalse(BedWarsItems.allowedTnt(x,64,3));
        assertFalse(BedWarsItems.allowedTnt(0,61,0));
        assertFalse(BedWarsItems.allowedTnt(0,96,0));
        assertFalse(BedWarsItems.allowedTnt(56,64,0));
        assertFalse(BedWarsItems.allowedTnt(0,64,-33));
        assertTrue(BedWarsItems.allowedTnt(0,64,3));
    }

    @Test void alwaysProtectBedsEndStoneTerrainAndOtherExplosives(){
        for(boolean tnt:List.of(false,true)){
            assertTrue(BedWarsItems.breakable(tnt,Material.RED_WOOL));
            assertTrue(BedWarsItems.breakable(tnt,Material.BLUE_WOOL));
            assertEquals(tnt,BedWarsItems.breakable(tnt,Material.OAK_PLANKS));
            for(Material type:List.of(Material.RED_BED,Material.BLUE_BED,Material.END_STONE,
                    Material.STONE,Material.GRASS_BLOCK,Material.TNT,Material.RESPAWN_ANCHOR,
                    Material.WATER,Material.CHEST,Material.AIR))
                assertFalse(BedWarsItems.breakable(tnt,type));
        }
    }

    private static BedWarsItems.FireballKb defaults()throws Exception{
        return BedWarsItems.FireballKb.read(ConfigTest.resource("config.yml"));
    }
    private static BedWarsItems.Impact atRest(BedWarsItems.FireballKb kb,boolean tnt,boolean self,Vector delta){
        return tnt?BedWarsItems.tntImpact(self,delta,new Vector()):kb.impact(self,delta,new Vector(),null);
    }

    @Test void jumpsLiftAndPushAwayWithoutExcessiveSelfDamage()throws Exception{
        var kb=defaults();
        for(boolean tnt:List.of(false,true)){
            var delta=new Vector(-1,.8,0);
            var jump=atRest(kb,tnt,true,delta);
            var enemy=atRest(kb,tnt,false,delta);
            assertTrue(jump.damage()>0&&jump.damage()<=3);
            assertTrue(enemy.damage()>jump.damage()&&enemy.damage()<=9);
            assertTrue(jump.velocity().getX()<-.7&&jump.velocity().getY()>.5);
            assertEquals(0,jump.velocity().getZ(),1e-8);
            var overhead=atRest(kb,tnt,true,new Vector(0,.8,0));
            assertEquals(0,overhead.velocity().getX(),1e-8);
            assertTrue(overhead.velocity().getY()>.6);
            var near=atRest(kb,tnt,false,new Vector());
            near.velocity().checkFinite();
            assertTrue(near.damage()>enemy.damage());
            assertNull(atRest(kb,tnt,false,new Vector(0,0,tnt?5:4)));
        }
    }

    @Test void jumpPreservesRunUpAndStillLiftsWhileFalling()throws Exception{
        var kb=defaults();
        Vector run=new Vector(.26,-1.5,.08);
        var lift=kb.impact(true,new Vector(0,.775,0),run,null);
        assertEquals(.26,lift.velocity().getX(),1e-9);
        assertEquals(.08,lift.velocity().getZ(),1e-9);
        assertTrue(lift.velocity().getY()>.8);
        assertEquals(new Vector(.26,-1.5,.08),run);
        var behind=kb.impact(true,new Vector(.8,.8,0),run,null);
        var ahead=kb.impact(true,new Vector(-.8,.8,0),run,null);
        assertTrue(behind.velocity().getX()>1.2);
        assertTrue(ahead.velocity().getX()<-.8);
        assertTrue(behind.velocity().getY()>.75);
        assertEquals(behind.velocity().getY(),ahead.velocity().getY());
        assertEquals(0,kb.impact(true,new Vector(0,-2,0),new Vector(),null).velocity().getY());
    }

    @Test void directHitFollowsFlightEvenAtZeroRangeOrAgainstAnIncomingSprint()throws Exception{
        var kb=defaults();
        for(int heading=0;heading<360;heading+=15){
            double a=Math.toRadians(heading);
            Vector axis=new Vector(Math.cos(a),0,Math.sin(a));
            Vector flight=axis.clone().multiply(1.4).setY(-.25);
            Vector against=axis.clone().multiply(-1.6).setY(-1.25);
            for(double offset:new double[]{-.05,0,.3,.6}){
                var hit=kb.impact(false,axis.clone().multiply(offset),against,flight);
                assertTrue(hit.velocity().dot(axis)>.9);
                assertEquals(.54,hit.velocity().getY(),1e-9);
                assertEquals(0,hit.velocity().getX()*axis.getZ()-hit.velocity().getZ()*axis.getX(),1e-9);
            }
            assertEquals(-.25,flight.getY());
            assertEquals(-1.25,against.getY());
        }
    }

    @Test void aWallOrBridgeHitIsRadialAndOnlyTheActualVictimUsesFlight()throws Exception{
        var kb=defaults();
        Vector away=new Vector(-.7,.4,0),flight=new Vector(0,-.1,1.4);
        var splash=kb.impact(false,away,new Vector(),null);
        var direct=kb.impact(false,away,new Vector(),flight);
        var jump=kb.impact(true,away,new Vector(),flight);
        assertEquals(-1.1,splash.velocity().getX(),1e-9);
        assertEquals(0,splash.velocity().getZ());
        assertEquals(1.1,direct.velocity().getZ(),1e-9);
        assertEquals(0,direct.velocity().getX(),1e-9);
        assertTrue(jump.velocity().getX()<-1);
        assertEquals(0,jump.velocity().getZ(),1e-9);
        assertEquals(splash.damage(),direct.damage());
        var nearVertical=kb.impact(false,new Vector(),new Vector(),new Vector(1e-12,-1.4,0));
        assertEquals(0,nearVertical.velocity().getX(),1e-8);
        assertEquals(.54,nearVertical.velocity().getY(),1e-9);
        assertEquals(splash,kb.impact(false,away,new Vector(),new Vector()));
    }

    @Test void powerTapersToZeroWithoutHalvingMovementAtTheRim()throws Exception{
        var kb=defaults();
        for(boolean self:List.of(true,false)){
            double previous=Double.MAX_VALUE;
            for(int i=10;i<40;i++){
                double distance=i*.1;
                var hit=kb.impact(self,new Vector(distance,0,0),new Vector(),null);
                assertTrue(hit.velocity().getX()>0&&hit.velocity().getX()<previous);
                previous=hit.velocity().getX();
                assertEquals((1-distance/4)*(self?2:6),hit.damage(),1e-10);
            }
            var motion=new Vector(-.25,-1,.05);
            var edge=kb.impact(self,new Vector(3.9999999,0,0),motion,null);
            assertTrue(edge.velocity().distance(motion)<1e-6);
            assertNull(kb.impact(self,new Vector(4,0,0),motion,null));
        }
    }

    @Test void explosionFootprintIsIndependentOfBuildingCeilingAndTnt() {
        assertTrue(BedWars.inside(0,95,0));
        assertFalse(BedWars.inside(0,96,0));
        for(int y:List.of(62,95,96,97,101)){
            assertTrue(BedWarsItems.allowedBlast(false,-56,y,-32));
            assertTrue(BedWarsItems.allowedBlast(false,55,y,31));
            assertFalse(BedWarsItems.allowedBlast(false,56,y,0));
            assertFalse(BedWarsItems.allowedBlast(false,0,y,-33));
            assertEquals(BedWars.inside(0,y,0),BedWarsItems.allowedBlast(true,0,y,0));
        }
        var tnt=BedWarsItems.tntImpact(false,new Vector(3,0,0),new Vector(-.2,.4,.2));
        assertEquals(3.6,tnt.damage(),1e-9);
        assertEquals(.56,tnt.velocity().getX(),1e-9);
        assertEquals(.53,tnt.velocity().getY(),1e-9);
        assertEquals(.1,tnt.velocity().getZ(),1e-9);
    }

    @Test void shotsBelongOnlyToTheTwoItemQueues(){
        var id=UUID.randomUUID();
        Room room=new Room("arena",id,false,new YamlConfiguration());
        room.matchMode=0;
        room.state=Room.State.PLAYING;
        room.alive.add(id);
        room.members.put(id,0);
        for(String key:List.of(BedWars.ITEMS,BedWars.LEGACY_ITEMS,BedWars.KIT,BedWars.LEGACY,"sword")){
            room.matchKey=key;
            assertEquals(key.equals(BedWars.ITEMS)||key.equals(BedWars.LEGACY_ITEMS),
                    BedWarsItems.current(room,room.generation,id));
        }
    }

    @Test void configUpgradesRetainOwnerValuesAndAxesAreIndependent()throws Exception{
        var config=new YamlConfiguration();
        config.set("config_version",20);
        String path="duels.bedwars-fireball-kb.";
        config.set(path+"self.horizontal",0);
        config.set(path+"enemy.vertical",0);
        config.set("duels.bedwars-maps",List.of("bd11"));
        FilesConfig.merge(config,ConfigTest.resource("config.yml"));
        var kb=BedWarsItems.FireballKb.read(config);
        assertEquals(new BedWarsItems.FireballKb(0,.86,1.10,0),kb);
        assertEquals(22,config.getInt("config_version"));
        assertEquals(List.of("bd11"),config.getStringList("duels.bedwars-maps"));
        var motion=new Vector(.25,-.4,.1);
        var delta=new Vector(.7,.5,0);
        var jump=kb.impact(true,delta,motion,null);
        var enemy=kb.impact(false,delta,motion,null);
        assertEquals(motion.getX(),jump.velocity().getX());
        assertEquals(motion.getZ(),jump.velocity().getZ());
        assertTrue(jump.velocity().getY()>.7);
        assertEquals(motion.getY(),enemy.velocity().getY());
        assertTrue(enemy.velocity().getX()>1);
        assertEquals(defaults().impact(false,delta,motion,null).damage(),enemy.damage());
        for(Object invalid:List.of(Double.NaN,Double.POSITIVE_INFINITY,-.1,2.1,"bad")){
            config.set(path+"enemy.horizontal",invalid);
            var error=assertThrows(IllegalArgumentException.class,()->BedWarsItems.FireballKb.read(config));
            assertTrue(error.getMessage().contains(path+"enemy.horizontal"));
        }
    }
}

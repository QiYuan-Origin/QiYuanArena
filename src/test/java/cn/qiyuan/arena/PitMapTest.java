package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PitMapTest {
    private static Room room(PitMap pit,int red,int blue){
        Room room=new Room("test",UUID.randomUUID(),false,new YamlConfiguration());
        room.matchMode=0;
        room.pit=pit;
        room.matchKey=PitMap.KEY;
        room.map=PitMap.KEY;
        for(int i=0;i<Math.max(red,blue);i++){
            if(i<red)room.members.put(UUID.randomUUID(),0);
            if(i<blue)room.members.put(UUID.randomUUID(),1);
        }
        return room;
    }

    @Test void bundledDefaultsAndOwnerSettingsRemainIndependentOfPrivateDuels()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var pit=PitMap.defaults(config);
        assertEquals(new PitMap(70,96,70),pit);
        assertEquals("70 × 96 × 70",pit.label());
        assertEquals("72 × 98 × 72",pit.outerLabel());
        var owner=new YamlConfiguration();
        owner.set("kakeng.x",76);
        FilesConfig.merge(owner,config);
        assertEquals(new PitMap(76,96,70),PitMap.defaults(owner));
        var duel=PitMap.read(owner,17,9,19);
        assertEquals(new PitMap(76,96,70),PitMap.defaults(owner));
        owner.set("kakeng.x",100);
        owner.set("kakeng.limits.min-x",60);
        assertEquals(new PitMap(17,9,19),duel);
        assertThrows(IllegalArgumentException.class,()->PitMap.read(owner,17,9,19));
    }

    @Test void rangeVolumeAndWorldHeightAreCheckedBeforeAPlayerCanEnter()throws Exception{
        var config=ConfigTest.resource("config.yml");
        assertEquals(new PitMap(16,8,16),PitMap.read(config,16,8,16));
        assertEquals(new PitMap(160,125,100),PitMap.read(config,160,125,100));
        assertEquals(new PitMap(16,192,160),PitMap.read(config,16,192,160));
        for(int[] size:List.of(new int[]{15,8,16},new int[]{16,7,16},new int[]{16,8,15},
                new int[]{161,8,16},new int[]{16,193,16},new int[]{16,8,161},new int[]{160,126,100})){
            assertThrows(IllegalArgumentException.class,()->PitMap.read(config,size[0],size[1],size[2]));
        }
        var largestHeight=new PitMap(16,382,16);
        assertDoesNotThrow(()->largestHeight.validateHeight(-64,320));
        assertThrows(IllegalArgumentException.class,()->largestHeight.validateHeight(-63,320));
        assertThrows(IllegalArgumentException.class,()->largestHeight.validateHeight(-64,319));
        config.set("kakeng.limits.max-y",500);
        assertThrows(IllegalArgumentException.class,()->PitMap.read(config,16,383,16));
        config.set("kakeng.limits.max-volume",1000);
        assertThrows(IllegalArgumentException.class,()->PitMap.defaults(config));
        config.set("kakeng.limits.max-volume",2_000_000);
        config.set("kakeng.z",70.5);
        assertThrows(IllegalArgumentException.class,()->PitMap.defaults(config));
    }

    @Test void canOnlyStartWithTwoSidesAndEnoughSeparatePockets(){
        var pit=new PitMap(16,8,16);
        Maps maps=new Maps(null);
        try{
            assertTrue(maps.valid(PitMap.KEY,2));
            assertFalse(maps.valid(PitMap.KEY,3));
        }finally{maps.close();}
        assertThrows(IllegalArgumentException.class,()->pit.validateTeams(room(pit,0,1)));
        assertThrows(IllegalArgumentException.class,()->pit.validateTeams(room(pit,1,9)));
        assertDoesNotThrow(()->pit.validateTeams(room(pit,8,8)));
        var ffa=room(pit,1,1);
        ffa.partySplit=PartySplit.initial(List.copyOf(ffa.members.keySet())).toggleFfa();
        assertThrows(IllegalArgumentException.class,()->pit.plan(ffa));
        var third=room(pit,1,1);
        third.members.put(UUID.randomUUID(),2);
        assertThrows(IllegalArgumentException.class,()->pit.plan(third));
    }

    @Test void defaultDuelHasExactlyFourAirBlocks(){
        var pit=new PitMap(70,96,70);
        assertArrayEquals(new int[]{470_396,37_632,4},countAndVerify(room(pit,1,1)));
    }

    @Test void asymmetricTeamsAndNonAlignedRectanglesOnlyExcavateReservedPockets(){
        for(var pit:List.of(new PitMap(31,33,17),new PitMap(32,8,32),new PitMap(16,8,16))){
            var room=room(pit,2,5);
            var plan=pit.plan(room);
            assertEquals(7,plan.size());
            assertEquals(7,new HashSet<>(plan.stream().map(p->p.at(null)).toList()).size());
            for(int team=0;team<2;team++){
                int side=team;
                var row=plan.stream().filter(p->p.team()==side).toList();
                for(int i=0;i<row.size();i++){
                    var spawn=row.get(i);
                    Location point=spawn.at(null);
                    assertEquals(spawn.x()+.5,point.getX());
                    assertEquals(spawn.z()+.5,point.getZ());
                    assertEquals(side==0?-90:90,point.getYaw());
                    assertEquals(-pit.x()/2+(side==0?0:pit.x()-1),spawn.x());
                    if(i>0)assertEquals(2,spawn.z()-row.get(i-1).z());
                    room.overworldSpawns.put(spawn.id(),Maps.coordinates(point));
                    assertEquals(point,pit.spawn(room,spawn.id()));
                }
                double center=(row.getFirst().z()+row.getLast().z()+1)/2D;
                assertTrue(Math.abs(center-pit.bounds().centerZ())<=.5D);
            }
            room.matchSpawns.put(-1,Maps.coordinates(plan.getFirst().at(null)));
            assertEquals(plan.getFirst().at(null),pit.spawn(room,null));
            int volume=pit.x()*pit.y()*pit.z();
            int shell=(pit.x()+2)*(pit.y()+2)*(pit.z()+2)-volume;
            assertArrayEquals(new int[]{volume-14,shell,14},countAndVerify(room));
        }
    }

    @Test void movementAndEditingExcludeAllSixFacesEvenWithAnUnrelatedMapConfiguration(){
        for(var pit:List.of(new PitMap(70,96,70),new PitMap(17,35,32))){
            var config=new YamlConfiguration();
            config.set("enabled",false);
            var bounds=Duels.matchBounds(room(pit,1,1),config,-64,320);
            assertEquals(pit.bounds(),bounds);
            int x=-pit.x()/2,y=bounds.buildMinY(),z=-pit.z()/2;
            assertTrue(bounds.pvpEditable(x,y,z));
            assertTrue(bounds.pvpEditable(x+pit.x()-1,y+pit.y()-1,z+pit.z()-1));
            assertTrue(bounds.contains(x+.5,Math.nextDown((double)y+pit.y()),z+.5));
            for(int[] cell:List.of(new int[]{x-1,y,z},new int[]{x+pit.x(),y,z},
                    new int[]{x,y-1,z},new int[]{x,y+pit.y(),z},new int[]{x,y,z-1},new int[]{x,y,z+pit.z()})){
                assertFalse(bounds.editable(cell[0],cell[1],cell[2]));
                assertFalse(bounds.pvpEditable(cell[0],cell[1],cell[2]));
                assertFalse(bounds.allowsMovement(new Location(null,cell[0]+.5,cell[1],cell[2]+.5),320));
            }
        }
    }

    private static int[] countAndVerify(Room room){
        var pit=room.pit;
        var plan=pit.plan(room);
        var roster=new ArrayList<>(plan);
        var generator=pit.generator(roster);
        roster.clear(); // The generator must not consult a mutable player list while on Paper workers.
        assertFalse(generator.shouldGenerateDecorations());
        assertFalse(generator.shouldGenerateStructures());
        assertFalse(generator.shouldGenerateCaves());
        assertFalse(generator.shouldGenerateSurface());
        var random=new Random(5);
        int x0=-pit.x()/2,z0=-pit.z()/2,y0=128-pit.y()/2;
        int x1=x0+pit.x(),y1=y0+pit.y(),z1=z0+pit.z();
        int[] counts=new int[3];
        for(int cx=(x0-2)>>4;cx<=(x1+1)>>4;cx++)for(int cz=(z0-2)>>4;cz<=(z1+1)>>4;cz++){
            var buffer=new ArenaLandGeneratorTest.Buffer();
            generator.generateNoise(null,random,cx,cz,buffer.data);
            for(int ix=0;ix<16;ix++)for(int iz=0;iz<16;iz++){
                int x=cx*16+ix,z=cz*16+iz;
                boolean shell=x>=x0-1&&x<=x1&&z>=z0-1&&z<=z1;
                boolean interior=x>=x0&&x<x1&&z>=z0&&z<z1;
                var pocket=plan.stream().filter(p->p.x()==x&&p.z()==z).findFirst().orElse(null);
                for(int y=-64;y<320;y++){
                    Material block=buffer.at(ix,y,iz);
                    if(!shell||y<y0-1||y>y1)assertNull(block);
                    else if(!interior||y==y0-1||y==y1){assertSame(Material.BEDROCK,block);counts[1]++;}
                    else if(pocket!=null&&(y==pocket.y()||y==pocket.y()+1)){assertSame(Material.AIR,block);counts[2]++;}
                    else{assertSame(Material.STONE,block);counts[0]++;}
                }
            }
        }
        return counts;
    }
}

package cn.qiyuan.arena;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MapValidationTest {
    @TempDir Path directory;
    Path world(String name)throws IOException{
        Path world=Files.createDirectories(directory.resolve(name));Files.write(world.resolve("level.dat"),new byte[]{1});return world;
    }
    @Test void importRequiresAnExistingDirectWorldFolderWithoutGeneratingOne()throws Exception{
        Path world=world("free_arena");assertEquals(world.toRealPath(),Maps.existingWorld(directory,"free_arena"));
        assertThrows(IOException.class,()->Maps.existingWorld(directory,"misspelled"));assertFalse(Files.exists(directory.resolve("misspelled")));
        Files.createDirectories(directory.resolve("incomplete"));assertThrows(IOException.class,()->Maps.existingWorld(directory,"incomplete"));
        Files.createDirectories(directory.resolve("not_a_world/level.dat"));assertThrows(IOException.class,()->Maps.existingWorld(directory,"not_a_world"));
    }
    @Test void importRejectsTraversalAbsoluteAndNestedPaths()throws Exception{
        world("world");
        for(String name:List.of(""," ",".","..","../world","world/..","world\\..","C:\\world","/world"))assertThrows(IOException.class,()->Maps.existingWorld(directory,name),name);
    }
    @Test void importedDimensionFollowsExistingDimensionFolders()throws Exception{
        Path normal=world("normal"),nether=world("nether"),end=world("end");
        Files.createDirectories(normal.resolve("region"));Files.createDirectories(normal.resolve("DIM-1/region"));
        Files.createDirectories(nether.resolve("DIM-1/region"));Files.createDirectories(end.resolve("DIM1/region"));
        assertEquals(World.Environment.NORMAL,Maps.existingEnvironment(normal));assertEquals(World.Environment.NETHER,Maps.existingEnvironment(nether));assertEquals(World.Environment.THE_END,Maps.existingEnvironment(end));
    }
    @Test void everyCoordinateMustBeNumericFiniteAndExactlyFiveValues(){
        assertTrue(Maps.point(List.of(1,65,2,90,0)));assertTrue(Maps.point(List.of(1.5,65.,2.5,-90.,0.)));
        for(Object value:List.of(List.of(),List.of(1,2,3,4),List.of(1,2,3,4,5,6),List.of(1,2,3,"90",0),List.of(1,2,3,Double.NaN,0),List.of(Double.POSITIVE_INFINITY,2,3,4,5),"1,2,3,4,5"))assertFalse(Maps.point(value));
        assertFalse(Maps.point(null));
    }
    @Test void publishedTemplateRequiresLevelDataAndActualRegionTerrain()throws Exception{
        Path world=world("template");assertFalse(Maps.templateReady(world));
        Files.createDirectories(world.resolve("region"));Files.writeString(world.resolve("region/not-region.txt"),"not terrain");assertFalse(Maps.templateReady(world));
        Files.writeString(world.resolve("region/r.-1.2.mca"),"terrain");assertTrue(Maps.templateReady(world));
        Files.delete(world.resolve("level.dat"));assertFalse(Maps.templateReady(world));
        Path end=world("end_template");Files.createDirectories(end.resolve("DIM1/region"));Files.writeString(end.resolve("DIM1/region/r.0.0.mca"),"terrain");assertTrue(Maps.templateReady(end));
    }
    @Test void nativeCollisionCheckAcceptsFullBlocksSlabsAndCarpetHeight(){
        for(double height:List.of(64.,64.5,64.0625)){
            World world=collisionWorld(List.of(new BoundingBox(0,63,0,1,height,1)),Material.AIR);
            assertDoesNotThrow(()->Maps.validateLocation(world,List.of(.5,height,.5,0.,0.),true));
        }
    }
    @Test void nativeCollisionCheckRejectsVoidLowCeilingAndHazards(){
        var location=List.of(.5,64.,.5,0.,0.);
        assertThrows(IllegalArgumentException.class,()->Maps.validateLocation(collisionWorld(List.of(),Material.AIR),location,true));
        assertThrows(IllegalArgumentException.class,()->Maps.validateLocation(collisionWorld(List.of(new BoundingBox(0,63,0,1,64,1),new BoundingBox(0,65,0,1,66,1)),Material.AIR),location,true));
        assertThrows(IllegalArgumentException.class,()->Maps.validateLocation(collisionWorld(List.of(new BoundingBox(0,63,0,1,64,1)),Material.FIRE),location,true));
    }
    @Test void spectatorCanFloatButAllPointsStayWithinHeightAndBorder(){
        World world=collisionWorld(List.of(),Material.AIR);
        assertDoesNotThrow(()->Maps.validateLocation(world,List.of(.5,80.,.5,0.,45.),false));
        for(List<Double> point:List.of(List.of(.5,-1.,.5,0.,0.),List.of(.5,319.,.5,0.,0.),List.of(2000.,64.,.5,0.,0.)))assertThrows(IllegalArgumentException.class,()->Maps.validateLocation(world,point,false));
    }
    @Test void entityCollisionCannotBeUsedAsTheOnlyFloor(){
        assertThrows(IllegalArgumentException.class,()->Maps.validateLocation(collisionWorld(List.of(),Material.AIR,true),List.of(.5,64.,.5,0.,0.),true));
    }
    @Test void pointValidationNeverGeneratesAMissingChunk(){
        World world=(World)Proxy.newProxyInstance(World.class.getClassLoader(),new Class<?>[]{World.class},(proxy,method,args)->switch(method.getName()){
            case "getMinHeight"->0;case "getMaxHeight"->320;
            case "getWorldBorder"->collisionWorld(List.of(),Material.AIR).getWorldBorder();
            case "loadChunk"->{assertEquals(false,args[2]);yield false;}
            default->throw new AssertionError("Unexpected generation or block query: "+method.getName());
        });
        assertThrows(IllegalArgumentException.class,()->Maps.validateLocation(world,List.of(.5,64.,.5,0.,0.),true));
    }
    private static World collisionWorld(List<BoundingBox> collisions,Material type){
        return collisionWorld(collisions,type,false);
    }
    private static World collisionWorld(List<BoundingBox> collisions,Material type,boolean entitySupport){
        WorldBorder border=(WorldBorder)Proxy.newProxyInstance(WorldBorder.class.getClassLoader(),new Class<?>[]{WorldBorder.class},(proxy,method,args)->{
            if(method.getName().equals("isInside"))return Math.abs(((org.bukkit.Location)args[0]).getX())<1000;
            throw new UnsupportedOperationException(method.getName());
        });
        return (World)Proxy.newProxyInstance(World.class.getClassLoader(),new Class<?>[]{World.class},(proxy,method,args)->switch(method.getName()){
            case "getMinHeight"->0;case "getMaxHeight"->320;case "getWorldBorder"->border;
            case "loadChunk"->{assertEquals(false,args[2]);yield true;}
            case "getBlockAt"->block(collisions,type,(int)args[0],(int)args[1],(int)args[2]);
            case "hasCollisionsIn"->collisions.stream().anyMatch(box->box.overlaps((BoundingBox)args[0]))||entitySupport&&((BoundingBox)args[0]).getMaxY()<64;
            default->throw new UnsupportedOperationException(method.getName());
        });
    }
    private static Block block(List<BoundingBox> collisions,Material type,int x,int y,int z){
        VoxelShape shape=(VoxelShape)Proxy.newProxyInstance(VoxelShape.class.getClassLoader(),new Class<?>[]{VoxelShape.class},(proxy,method,args)->{
            if(method.getName().equals("getBoundingBoxes"))return collisions.stream().filter(box->(int)Math.floor(box.getMinX())==x&&(int)Math.floor(box.getMinY())==y&&(int)Math.floor(box.getMinZ())==z).map(box->box.clone().shift(-x,-y,-z)).toList();
            throw new UnsupportedOperationException(method.getName());
        });
        return (Block)Proxy.newProxyInstance(Block.class.getClassLoader(),new Class<?>[]{Block.class},(proxy,method,args)->switch(method.getName()){
            case "getType"->type;case "isLiquid"->type==Material.WATER||type==Material.LAVA;case "getCollisionShape"->shape;
            default->throw new UnsupportedOperationException(method.getName());
        });
    }
}

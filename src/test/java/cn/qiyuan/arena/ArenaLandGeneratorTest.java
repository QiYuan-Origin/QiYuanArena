package cn.qiyuan.arena;

import java.lang.reflect.Proxy;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.generator.ChunkGenerator.ChunkData;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArenaLandGeneratorTest {
    @Test void menuAndParserOnlyAllowTheFourLandBiomes() throws Exception {
        assertEquals(List.of("plains","snowy_plains","mushroom_fields","desert"),OverworldMap.biomes());
        assertNull(OverworldMap.parse("ow-64-ocean"));
        assertNull(OverworldMap.parse("ow-128-forest"));
        assertFalse(OverworldMap.allowed("ow-512-ocean",null));
        var config=new YamlConfiguration();
        config.load(new java.io.File("src/main/resources/menus/main.yml"));
        var icons=config.getConfigurationSection("arena.buttons.map-biome.icons");
        assertNotNull(icons);
        assertEquals(4,icons.getKeys(false).size());
        var seen=EnumSet.noneOf(Material.class);
        for(String biome:OverworldMap.biomes()){
            Material icon=ArenaLandGenerator.icon(biome);
            assertEquals(icon.name(),icons.getString(biome));
            assertTrue(seen.add(icon));
        }
        assertEquals(Material.GRASS_BLOCK,ArenaLandGenerator.surface("snowy_plains"));
        assertEquals(Material.SNOW_BLOCK,ArenaLandGenerator.icon("snowy_plains"));
    }

    @Test void flatLargeFloorHasNinetyDiggableLayersAndNoDecorations(){
        for(String key:List.of("plains","mushroom_fields")){
            var map=OverworldMap.floor(key);
            assertEquals(map,OverworldMap.parse(map.id()));
            assertNotEquals(map.id(),new OverworldMap(128,key).id());
            assertTrue(MatchFlow.largeMap(map.id(),null));
            assertTrue(map.allowed(null));
            assertNotEquals(map,map.cycleFloor(false));
            assertEquals(map,map.cycleFloor(false).cycleFloor(true));
            var bounds=map.bounds(-64,320);
            assertFalse(bounds.editable(0,-11,0));
            assertTrue(bounds.editable(-64,-10,63));
            assertFalse(bounds.editable(64,79,0));
            var generator=testGenerator(map,3821L);
            assertEquals(80,generator.getFixedSpawnLocation(null,null).getBlockY());
            for(int cx=-4;cx<4;cx++)for(int cz=-4;cz<4;cz++){
                var buf=new Buffer();
                generator.generateNoise(null,new Random(0),cx,cz,buf.data);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                    assertEquals(80,generator.getBaseHeight(null,null,cx*16+x,cz*16+z,org.bukkit.HeightMap.WORLD_SURFACE));
                    assertEquals(Material.BEDROCK,buf.at(x,-11,z));
                    for(int y=-10;y<76;y++)assertEquals(Material.STONE,buf.at(x,y,z));
                    for(int y=76;y<79;y++)assertEquals(Material.DIRT,buf.at(x,y,z));
                    assertEquals(key.equals("plains")?Material.GRASS_BLOCK:Material.MYCELIUM,buf.at(x,79,z));
                    for(int y=80;y<320;y++)assertNull(buf.at(x,y,z));
                }
            }
            var wall=new Buffer();
            generator.generateNoise(null,new Random(0),4,-5,wall.data);
            assertEquals(Material.BARRIER,wall.at(0,79,15));
            assertNull(wall.at(1,79,15));
        }
        for(String id:List.of("ow-64-flat-plains","ow-128-flat-desert","ow-128-flat-","ow-512-flat-mushroom_fields"))
            assertFalse(OverworldMap.allowed(id,null));
    }

    @Test void oldMenusGainFloorOptionsWithoutReplacingOwnerLore() throws Exception {
        var config=new YamlConfiguration();
        config.load(new java.io.File("src/main/resources/menus/main.yml"));
        var previous=new YamlConfiguration();
        previous.set("config_version",37);
        previous.set("arena.buttons.map-large.lore",List.of("自定义"));
        FilesConfig.merge(previous,config);
        assertEquals(List.of("自定义"),previous.getStringList("arena.buttons.map-large.lore"));
        assertEquals("MYCELIUM",previous.getString("arena.buttons.map-floor.icons.mushroom_fields"));
        assertEquals("GRASS_BLOCK",previous.getString("arena.buttons.map-floor.icons.plains"));
        assertEquals(config.getStringList("arena.buttons.map-floor.lore"),previous.getStringList("arena.buttons.map-floor.lore"));
    }

    @Test void heightIsContinuousAcrossChunkAndNegativeCoordinateBoundaries(){
        var map=new OverworldMap(512,"plains");
        var terrain=testGenerator(map,327L);
        var other=testGenerator(map,991L);
        int different=0;
        for(int x=-256;x<256;x++)for(int z=-256;z<256;z++){
            int h=terrain.surfaceY(x,z);
            assertTrue(h>=65&&h<80);
            assertTrue(Math.abs(h-terrain.surfaceY(x-1,z))<=1);
            assertTrue(Math.abs(h-terrain.surfaceY(x,z-1))<=1);
            if(h!=other.surfaceY(x,z))different++;
        }
        assertTrue(different>100000);
    }

    @Test void generatesSolidDryChunksWithOresAndSkipsOutsideBorder(){
        for(String biome:OverworldMap.biomes()){
            var generator=testGenerator(new OverworldMap(64,biome),-17);
            var chunk=new Buffer();
            generator.generateNoise(null,new Random(1),-2,1,chunk.data);
            var again=new Buffer();
            generator.generateNoise(null,new Random(2),-2,1,again.data);
            assertArrayEquals(chunk.blocks,again.blocks);
            assertArrayEquals(chunk.states,again.states);
            if(biome.equals("snowy_plains"))
                assertEquals(generator.surfaceY(0,0)+1.0,generator.getFixedSpawnLocation(null,null).getY(),0.0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                int y=generator.surfaceY(x-32,z+16);
                assertEquals(Material.BEDROCK,chunk.at(x,-64,z));
                assertEquals(ArenaLandGenerator.surface(biome),chunk.at(x,y,z));
                for(int i=-64;i<=y;i++)assertNotNull(chunk.at(x,i,z));
                if(biome.equals("snowy_plains")){
                    assertEquals("minecraft:grass_block[snowy=true]",chunk.states[chunk.index(x,y,z)]);
                    assertTrue(chunk.at(x,y+1,z)==Material.SNOW||chunk.at(x,y+1,z)==Material.SPRUCE_LOG||chunk.at(x,y+1,z)==Material.SPRUCE_LEAVES);
                    assertEquals(y+1,generator.getBaseHeight(null,null,x-32,z+16,org.bukkit.HeightMap.MOTION_BLOCKING));
                    assertEquals(y+2,generator.getBaseHeight(null,null,x-32,z+16,org.bukkit.HeightMap.WORLD_SURFACE));
                }
            }
            var blocks=Arrays.asList(chunk.blocks);
            assertFalse(blocks.contains(Material.WATER));
            assertFalse(blocks.contains(Material.LAVA));
            assertTrue(blocks.contains(Material.DIAMOND_ORE));
            assertTrue(blocks.contains(Material.IRON_ORE));
            var out=new Buffer();
            generator.generateNoise(null,new Random(),3,0,out.data);
            generator.generateNoise(null,new Random(),0,-4,out.data);
            assertTrue(Arrays.stream(out.blocks).allMatch(Objects::isNull));
        }
    }

    @Test void fullHeightBarrierSurroundsAllFourSizesWithoutReplacingTerrain(){
        for(int size:new int[]{64,128,256,512}){
            var generator=testGenerator(new OverworldMap(size,"plains"),13L);
            int h=size/2;
            int count=0;
            for(int x=-h-1;x<=h;x++)for(int z=-h-1;z<=h;z++){
                boolean edge=x==-h-1||x==h||z==-h-1||z==h;
                assertEquals(edge,generator.onWall(x,z));
                if(edge)count++;
            }
            assertEquals(4*size+4,count);
            for(int cx:new int[]{-h/16-1,0,h/16})for(int cz:new int[]{-h/16-1,0,h/16}){
                if(cx==0&&cz==0)continue;
                var buf=new Buffer();
                generator.generateNoise(null,new Random(),cx,cz,buf.data);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                    var wall=generator.onWall(cx*16+x,cz*16+z);
                    for(int y=-64;y<320;y++)assertEquals(wall?Material.BARRIER:null,buf.at(x,y,z));
                }
            }
        }
    }

    @Test void addsSparseSeededTreesOnlyToGrassAndSnowBiomesAwayFromSpawns(){
        for(String biome:OverworldMap.biomes()){
            var map=new OverworldMap(64,biome);
            var generator=testGenerator(map,-17);
            int trunkBlocks=0;
            int leafBlocks=0;
            for(int chunkX=-2;chunkX<2;chunkX++)for(int chunkZ=-2;chunkZ<2;chunkZ++){
                var chunk=new Buffer();
                generator.generateNoise(null,new Random(0),chunkX,chunkZ,chunk.data);
                var repeat=new Buffer();
                generator.generateNoise(null,new Random(9),chunkX,chunkZ,repeat.data);
                assertArrayEquals(chunk.blocks,repeat.blocks);
                assertArrayEquals(chunk.states,repeat.states);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=-64;y<120;y++){
                    Material block=chunk.at(x,y,z);
                    if(block==Material.OAK_LEAVES||block==Material.SPRUCE_LEAVES){
                        leafBlocks++;
                        assertTrue(chunk.states[chunk.index(x,y,z)].contains("persistent=true"));
                    }
                    if(block==Material.OAK_LEAVES||block==Material.SPRUCE_LEAVES||block==Material.OAK_LOG||block==Material.SPRUCE_LOG){
                        int worldX=chunkX*16+x,worldZ=chunkZ*16+z;
                        assertTrue(Math.abs(worldX)<=map.size()/2-6);
                        assertTrue(Math.abs(worldZ)<=map.size()/2-6);
                    }
                    if(block!=Material.OAK_LOG&&block!=Material.SPRUCE_LOG)continue;
                    trunkBlocks++;
                    int worldX=chunkX*16+x,worldZ=chunkZ*16+z;
                    double radius=Math.hypot(worldX,worldZ);
                    double clearRadius=8;
                    assertTrue(radius>=clearRadius);
                    assertTrue(Math.abs(radius-map.size()/4.0)>=clearRadius);
                }
            }
            if(biome.equals("plains")||biome.equals("snowy_plains")){
                assertTrue(trunkBlocks>=16);
                assertTrue(leafBlocks>0);
            }else{
                assertEquals(0,trunkBlocks);
                assertEquals(0,leafBlocks);
            }
        }
    }

    private static ArenaLandGenerator testGenerator(OverworldMap map,long seed){
        return new ArenaLandGenerator(map,seed,
                blockData(Material.GRASS_BLOCK,"snowy=true"),
                blockData(Material.SNOW,"layers=1"),
                blockData(Material.OAK_LEAVES,"distance=1,persistent=true"),
                blockData(Material.SPRUCE_LEAVES,"distance=1,persistent=true"));
    }

    private static BlockData blockData(Material material,String properties){
        return (BlockData)Proxy.newProxyInstance(BlockData.class.getClassLoader(),new Class<?>[]{BlockData.class},
                (proxy,method,args)->switch(method.getName()){
                    case "getMaterial" -> material;
                    case "getAsString" -> "minecraft:"+material.name().toLowerCase(Locale.ROOT)+"["+properties+"]";
                    case "clone" -> proxy;
                    case "toString" -> "minecraft:"+material.name().toLowerCase(Locale.ROOT)+"["+properties+"]";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    static class Buffer {
        final Material[] blocks=new Material[16*16*384];
        final String[] states=new String[blocks.length];
        int index(int x,int y,int z){return (y+64)*256+x*16+z;}
        Material at(int x,int y,int z){return blocks[index(x,y,z)];}
        final ChunkData data=(ChunkData)Proxy.newProxyInstance(ChunkData.class.getClassLoader(),new Class<?>[]{ChunkData.class},
            (proxy,method,args)->{
                if(method.getName().equals("getMinHeight"))return -64;
                if(method.getName().equals("getMaxHeight"))return 320;
                boolean region=method.getName().equals("setRegion");
                if(!region&&!method.getName().equals("setBlock"))throw new AssertionError(method);
                int x=(int)args[0],y=(int)args[1],z=(int)args[2];
                int x1=region?(int)args[3]:x+1,y1=region?(int)args[4]:y+1,z1=region?(int)args[5]:z+1;
                assertTrue(x>=0&&z>=0&&x1<=16&&z1<=16&&y>=-64&&y1<=320);
                Object state=args[args.length-1];
                Material material=state instanceof Material block?block:((BlockData)state).getMaterial();
                String blockData=state instanceof BlockData data?data.getAsString():null;
                for(int i=x;i<x1;i++)for(int j=y;j<y1;j++)for(int k=z;k<z1;k++)
                    {int index=index(i,j,k);blocks[index]=material;states[index]=blockData;}
                return null;
            });
    }
}

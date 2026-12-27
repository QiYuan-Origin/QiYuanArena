package cn.qiyuan.arena;

import java.util.Random;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

/** Immutable, chunk-local terrain for disposable matches. No Bukkit world reads on workers. */
final class ArenaLandGenerator extends ChunkGenerator {
    private final int half;
    private final long seed;
    private final Material top,soil;
    private final boolean desert,snowy,plains,flat;
    private final BlockData snowyGrass,snowLayer,oakLeaves,spruceLeaves;

    ArenaLandGenerator(OverworldMap map,long seed){
        this(map,seed,
                Bukkit.createBlockData("minecraft:grass_block[snowy=true]"),
                Bukkit.createBlockData("minecraft:snow[layers=1]"),
                Bukkit.createBlockData("minecraft:oak_leaves[distance=1,persistent=true]"),
                Bukkit.createBlockData("minecraft:spruce_leaves[distance=1,persistent=true]"));
    }

    ArenaLandGenerator(OverworldMap map,long seed,BlockData snowyGrass,BlockData snowLayer,BlockData oakLeaves,BlockData spruceLeaves){
        half=map.size()/2;
        flat=map.flat();
        this.seed=seed;
        top=surface(map.biomeKey());
        desert=top==Material.SAND;
        snowy=map.biomeKey().equals("snowy_plains");
        plains=map.biomeKey().equals("plains");
        soil=desert?Material.SANDSTONE:Material.DIRT;
        this.snowyGrass=snowyGrass;
        this.snowLayer=snowLayer;
        this.oakLeaves=oakLeaves;
        this.spruceLeaves=spruceLeaves;
    }

    static Material surface(String biome){
        return switch(biome){
            case "plains" -> Material.GRASS_BLOCK;
            case "snowy_plains" -> Material.GRASS_BLOCK;
            case "mushroom_fields" -> Material.MYCELIUM;
            case "desert" -> Material.SAND;
            default -> throw new IllegalArgumentException(biome);
        };
    }

    static Material icon(String biome){
        return switch(biome){
            case "snowy_plains" -> Material.SNOW_BLOCK;
            case "mushroom_fields" -> Material.RED_MUSHROOM_BLOCK;
            default -> surface(biome);
        };
    }

    private static long hash(long seed,int x,int z){
        long h=seed+x*0x9E3779B97F4A7C15L+z*0xC2B2AE3D27D4EB4FL;
        h=(h^(h>>>30))*0xBF58476D1CE4E5B9L;
        h=(h^(h>>>27))*0x94D049BB133111EBL;
        return h^(h>>>31);
    }

    private static double value(long seed,int x,int z){
        return (hash(seed,x,z)>>>11)*0x1.0p-52-1.0;
    }

    private static double smooth(double x){return x*x*(3-2*x);}

    private static double hills(long seed,int x,int z,int span){
        int i=Math.floorDiv(x,span),j=Math.floorDiv(z,span);
        double u=smooth((x-i*span)/(double)span),v=smooth((z-j*span)/(double)span);
        double a=value(seed,i,j)*(1-u)+value(seed,i+1,j)*u;
        double b=value(seed,i,j+1)*(1-u)+value(seed,i+1,j+1)*u;
        return a*(1-v)+b*v;
    }

    int surfaceY(int x,int z){
        if(flat)return OverworldMap.SURFACE_Y;
        // Gradients of both layers together stay below one block per step.
        return 72+(int)Math.round(5*hills(seed,x,z,32)+1.5*hills(~seed,x,z,12));
    }

    private boolean inside(int x,int z){return x>=-half&&x<half&&z>=-half&&z<half;}

    boolean onWall(int x,int z){
        return x>=-half-1&&x<=half&&z>=-half-1&&z<=half&&!inside(x,z);
    }

    @Override public int getBaseHeight(WorldInfo world,Random random,int x,int z,HeightMap heightMap){
        boolean includeSnow = snowy && (heightMap == HeightMap.WORLD_SURFACE || heightMap == HeightMap.WORLD_SURFACE_WG);
        if(onWall(x,z))return world.getMaxHeight();
        return inside(x,z)?surfaceY(x,z)+(includeSnow?2:1):world.getMinHeight();
    }

    @Override public Location getFixedSpawnLocation(World world,Random random){
        return new Location(world,.5,surfaceY(0,0)+1,.5);
    }

    @Override public boolean shouldGenerateDecorations(){return false;}

    @Override public void generateNoise(WorldInfo world,Random random,int chunkX,int chunkZ,ChunkData data){
        int x0=chunkX<<4,z0=chunkZ<<4;
        // Keep all playable columns. Generate just one vertical shell on the outside,
        // including the four diagonal chunks. No main-thread perimeter scans or chunk loads.
        if(!inside(x0,z0)){
            if(x0>half||z0>half||x0+15< -half-1||z0+15< -half-1)return;
            int minX=Math.max(0,-half-1-x0),minZ=Math.max(0,-half-1-z0);
            int maxX=Math.min(16,half+1-x0),maxZ=Math.min(16,half+1-z0);
            if(minX<maxX&&minZ<maxZ)
                data.setRegion(minX,data.getMinHeight(),minZ,maxX,data.getMaxHeight(),maxZ,Material.BARRIER);
            return;
        }
        if(flat){
            // Large arenas use the same 90 playable layers as the existing diggable maps.
            int base=OverworldMap.FOUNDATION_Y,y=OverworldMap.SURFACE_Y;
            data.setRegion(0,base,0,16,base+1,16,Material.BEDROCK);
            data.setRegion(0,base+1,0,16,y-3,16,Material.STONE);
            data.setRegion(0,y-3,0,16,y,16,Material.DIRT);
            data.setRegion(0,y,0,16,y+1,16,top);
            return;
        }
        int floor=data.getMinHeight();
        data.setRegion(0,floor,0,16,floor+1,16,Material.BEDROCK);
        data.setRegion(0,floor+1,0,16,61,16,Material.STONE);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            int y=surfaceY(x0+x,z0+z);
            data.setRegion(x,61,z,x+1,y-3,z+1,Material.STONE);
            data.setRegion(x,y-3,z,x+1,y,z+1,soil);
            if(snowy)data.setBlock(x,y,z,snowyGrass.clone());
            else data.setBlock(x,y,z,top);
            if(snowy)data.setBlock(x,y+1,z,snowLayer.clone());
            long pattern=hash(~seed,x0+x,z0+z);
            if((pattern&31)==0){
                if(plains)data.setBlock(x,y+1,z,Material.SHORT_GRASS);
                if(top==Material.MYCELIUM)data.setBlock(x,y+1,z,(pattern&32)==0?Material.RED_MUSHROOM:Material.BROWN_MUSHROOM);
                if(desert&&(pattern&96)==0)data.setBlock(x,y+1,z,Material.DEAD_BUSH);
            }
        }
        // Small buried seams, independent of chunk scheduling and of other worlds.
        var rng=new Random(hash(seed,chunkX,chunkZ));
        for(int i=0;i<24;i++){
            Material ore=i<10?Material.COAL_ORE:i<17?Material.IRON_ORE:i<20?Material.COPPER_ORE:
                    i<22?Material.GOLD_ORE:i==22?Material.REDSTONE_ORE:Material.DIAMOND_ORE;
            int x=rng.nextInt(15),z=rng.nextInt(15);
            int y=rng.nextInt(floor+1,i<20?60:i<23?30:10);
            data.setRegion(x,y,z,x+2,y+1,z+2,ore);
            data.setBlock(x,y+1,z,ore);
        }
        generateTrees(data,chunkX,chunkZ,x0,z0);
    }

    private void generateTrees(ChunkData data,int chunkX,int chunkZ,int x0,int z0){
        if(!plains&&!snowy)return;
        long pattern=hash(seed^0x6A09E667F3BCC909L,chunkX,chunkZ);
        int corner=half-8;
        for(int xSign=-1;xSign<=1;xSign+=2)for(int zSign=-1;zSign<=1;zSign+=2){
            int worldX=xSign*corner,worldZ=zSign*corner;
            if(Math.floorDiv(worldX,16)!=chunkX||Math.floorDiv(worldZ,16)!=chunkZ)continue;
            int localX=worldX-x0,localZ=worldZ-z0;
            if(snowy)placeSpruce(data,localX,surfaceY(worldX,worldZ),localZ,pattern);
            else placeOak(data,localX,surfaceY(worldX,worldZ),localZ,pattern);
            return;
        }
        if((pattern&7L)!=0)return;
        int localX=3+Math.floorMod((int)(pattern>>>8),10);
        int localZ=3+Math.floorMod((int)(pattern>>>20),10);
        int worldX=x0+localX,worldZ=z0+localZ;
        if(nearBoundary(worldX,worldZ)||inSpawnArea(worldX,worldZ)||nearCornerTree(worldX,worldZ,corner))return;
        int groundY=surfaceY(worldX,worldZ);
        if(snowy)placeSpruce(data,localX,groundY,localZ,pattern);
        else placeOak(data,localX,groundY,localZ,pattern);
    }

    private boolean nearCornerTree(int x,int z,int corner){
        for(int xSign=-1;xSign<=1;xSign+=2)for(int zSign=-1;zSign<=1;zSign+=2)
            if(Math.hypot(x-xSign*corner,z-zSign*corner)<8)return true;
        return false;
    }

    private boolean nearBoundary(int x,int z){
        return Math.abs(x)>half-8||Math.abs(z)>half-8;
    }

    private boolean inSpawnArea(int x,int z){
        double radius=Math.hypot(x,z);
        double clearRadius=Math.max(6.0,Math.min(12.0,half/4.0));
        return radius<clearRadius||Math.abs(radius-half/2.0)<clearRadius;
    }

    private void placeOak(ChunkData data,int x,int groundY,int z,long pattern){
        int height=4+(int)((pattern>>>32)&1L);
        for(int offset=1;offset<=height;offset++)data.setBlock(x,groundY+offset,z,Material.OAK_LOG);
        for(int layer=height-2;layer<=height+1;layer++){
            int radius=layer>=height?1:2;
            int y=groundY+layer;
            for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
                if(Math.abs(dx)==radius&&Math.abs(dz)==radius&&((hash(pattern,dx,dz)&1L)==0))continue;
                if(dx==0&&dz==0&&layer<=height)continue;
                data.setBlock(x+dx,y,z+dz,oakLeaves.clone());
            }
        }
    }

    private void placeSpruce(ChunkData data,int x,int groundY,int z,long pattern){
        int height=7+(int)((pattern>>>32)&1L);
        for(int offset=1;offset<=height;offset++)data.setBlock(x,groundY+offset,z,Material.SPRUCE_LOG);
        for(int layer=height-5;layer<=height+1;layer++){
            int fromTop=height+1-layer;
            int radius=fromTop==0?0:fromTop<=2?1:fromTop==3?2:fromTop==4?1:2;
            int y=groundY+layer;
            for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
                if(Math.abs(dx)==radius&&Math.abs(dz)==radius&&radius>0&&((hash(pattern^layer,dx,dz)&1L)==0))continue;
                if(dx==0&&dz==0&&layer<=height)continue;
                data.setBlock(x+dx,y,z+dz,spruceLeaves.clone());
            }
        }
    }
}

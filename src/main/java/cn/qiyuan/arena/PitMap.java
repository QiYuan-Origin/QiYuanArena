package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.GameRules;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

/** Frozen interior dimensions. The one-block shell never belongs to the editable area. */
record PitMap(int x,int y,int z) {
    static final String KEY="kakeng";
    private static final int WORLD_MIDDLE=128;

    PitMap {
        // At least one stone layer below the feet and above the head. No touching spawn columns.
        if(x<3||y<4||z<1||x>59_999_960||z>59_999_960)
            throw new IllegalArgumentException("卡坑尺寸不足以容纳出生点或超出世界边界。");
        if(y>382)throw new IllegalArgumentException("卡坑高度加上两层基岩后超出主世界高度。");
    }

    static boolean active(Room room){return room!=null&&KEY.equals(room.matchKey);}

    static PitMap defaults(ConfigurationSection config){
        return read(config,integer(config,"x",70),integer(config,"y",96),integer(config,"z",70));
    }

    static PitMap read(ConfigurationSection config,int x,int y,int z){
        dimension(config,"x","长度",x,16,160);
        dimension(config,"y","高度",y,8,192);
        dimension(config,"z","宽度",z,16,160);
        int maximum=integer(config,"limits.max-volume",2_000_000);
        // Compare before multiplying by z so an invalid huge configured limit cannot wrap around.
        if(maximum<=0||(long)x*y>maximum/(long)z)
            throw new IllegalArgumentException("卡坑内部体积不能超过 "+maximum+" 格。");
        return new PitMap(x,y,z);
    }

    private static int integer(ConfigurationSection config,String key,int fallback){
        String path=KEY+"."+key;
        if(config==null||!config.contains(path))return fallback;
        if(!config.isInt(path))throw new IllegalArgumentException("卡坑配置 "+path+" 需要整数。");
        return config.getInt(path);
    }

    private static void dimension(ConfigurationSection config,String axis,String name,int value,int floor,int ceiling){
        int min=integer(config,"limits.min-"+axis,floor),max=integer(config,"limits.max-"+axis,ceiling);
        if(min<1||max<min)throw new IllegalArgumentException("卡坑"+name+"限制无效。");
        if(value<min||value>max)throw new IllegalArgumentException("卡坑"+name+"应为 "+min+"～"+max+" 格。");
    }

    String label(){return x+" × "+y+" × "+z;}
    String outerLabel(){return (x+2)+" × "+(y+2)+" × "+(z+2);}

    private int left(){return -x/2;}
    private int bottom(){return WORLD_MIDDLE-y/2;}
    private int back(){return -z/2;}

    void validateHeight(int minHeight,int maxHeight){
        if(bottom()-1<minHeight||bottom()+y>=maxHeight)
            throw new IllegalArgumentException("卡坑外层基岩超出当前世界高度。");
    }

    ArenaBounds bounds(){
        // ArenaBounds uses a closed interval for Y but half-open intervals for X/Z.
        return new ArenaBounds(true,left()+x/2D,back()+z/2D,x/2D,z/2D,bottom(),
                Math.nextDown((double)bottom()+y),true,bottom(),bottom()+y-1,false);
    }

    void validateTeams(Room room){
        if(room.teams!=2||room.ffa())throw new IllegalArgumentException("卡坑仅支持红蓝两队对抗。");
        int[] counts=new int[2];
        for(Integer team:room.members.values()){
            if(team==null||team<0||team>1)throw new IllegalArgumentException("卡坑队伍分配无效。");
            counts[team]++;
        }
        for(int count:counts){
            if(count==0)throw new IllegalArgumentException("卡坑的红队与蓝队都需要至少一名玩家。");
            if(2L*count-1>z)throw new IllegalArgumentException("卡坑宽度不足，请为本场设置至少 "+(2*count-1)+" 格宽度。");
        }
    }

    record Spawn(UUID id,int team,int x,int y,int z){
        Location at(World world){return new Location(world,x+.5,y,z+.5,team==0?-90:90,0);}
    }

    /** Freeze member order before Paper can submit the first terrain task. */
    List<Spawn> plan(Room room){
        validateTeams(room);
        var result=new ArrayList<Spawn>(room.members.size());
        for(int team=0;team<2;team++){
            int side=team;
            var members=room.members.entrySet().stream().filter(e->e.getValue()==side).toList();
            int startZ=back()+(z-(2*members.size()-1))/2;
            for(int i=0;i<members.size();i++)
                result.add(new Spawn(members.get(i).getKey(),team,team==0?left():left()+x-1,
                        bottom()+(y-2)/2,startZ+2*i));
        }
        return List.copyOf(result);
    }

    Location spawn(Room room,UUID id){
        List<Double> point=id==null?room.matchSpawns.get(-1):room.overworldSpawns.get(id);
        if(point==null)throw new IllegalStateException("卡坑出生位置缺失。");
        return new Location(room.world,point.get(0),point.get(1),point.get(2),point.get(3).floatValue(),point.get(4).floatValue());
    }

    void spawnLocations(Room room,World world,List<Spawn> plan){
        room.matchSpawns.clear();
        room.overworldSpawns.clear();
        for(Spawn position:plan){
            var point=Maps.coordinates(position.at(world));
            Maps.validateLocation(world,point,true);
            room.overworldSpawns.put(position.id,point);
            room.matchSpawns.putIfAbsent(position.team,point);
        }
        // Spectators share a fighter's existing air pocket. Never drill an extra shaft for them.
        room.matchSpawns.put(-1,room.matchSpawns.get(0));
    }

    World createWorld(String name,List<Spawn> plan){
        var world=new WorldCreator(name).environment(World.Environment.NORMAL)
                .generator(generator(plan)).generateStructures(false).createWorld();
        if(world==null)throw new IllegalStateException("无法创建卡坑地图。");
        validateHeight(world.getMinHeight(),world.getMaxHeight());
        if(!world.setGameRule(GameRules.LOCATOR_BAR,false)||!world.setGameRule(GameRules.SPAWN_MOBS,false)
                ||!world.setGameRule(GameRules.RESPAWN_RADIUS,0)||!world.setGameRule(GameRules.BLOCK_DROPS,true))
            throw new IllegalStateException("无法设置卡坑世界规则。");
        return world;
    }

    CompletableFuture<Void> prepareChunks(World world){
        var chunks=new ArrayList<CompletableFuture<?>>();
        for(int cx=(left()-1)>>4;cx<=(left()+x)>>4;cx++)
            for(int cz=(back()-1)>>4;cz<=(back()+z)>>4;cz++)
                chunks.add(world.getChunkAtAsync(cx,cz,true));
        return CompletableFuture.allOf(chunks.toArray(CompletableFuture<?>[]::new));
    }

    ChunkGenerator generator(List<Spawn> plan){
        final List<Spawn> positions=List.copyOf(plan);
        return new ChunkGenerator(){
            @Override public boolean shouldGenerateNoise(){return false;}
            @Override public boolean shouldGenerateSurface(){return false;}
            @Override public boolean shouldGenerateCaves(){return false;}
            @Override public boolean shouldGenerateDecorations(){return false;}
            @Override public boolean shouldGenerateMobs(){return false;}
            @Override public boolean shouldGenerateStructures(){return false;}

            @Override public Location getFixedSpawnLocation(World world,Random random){
                return positions.getFirst().at(world);
            }
            @Override public int getBaseHeight(WorldInfo world,Random random,int px,int pz,HeightMap type){
                return px>=left()-1&&px<=left()+x&&pz>=back()-1&&pz<=back()+z
                        ?bottom()+y+1:world.getMinHeight();
            }
            @Override public void generateNoise(WorldInfo world,Random random,int chunkX,int chunkZ,ChunkData data){
                validateHeight(data.getMinHeight(),data.getMaxHeight());
                int x0=chunkX<<4,z0=chunkZ<<4;
                fill(data,x0,z0,1,Material.BEDROCK);
                fill(data,x0,z0,0,Material.STONE);
                for(Spawn point:positions){
                    if(point.x>>4!=chunkX||point.z>>4!=chunkZ)continue;
                    int localX=point.x-x0,localZ=point.z-z0;
                    data.setRegion(localX,point.y,localZ,localX+1,point.y+2,localZ+1,Material.AIR);
                }
            }
            private void fill(ChunkData data,int x0,int z0,int shell,Material block){
                // Clip each box independently: an edge chunk may contain stone, bedrock and void.
                int x1=Math.max(0,left()-shell-x0),x2=Math.min(16,left()+x+shell-x0);
                int z1=Math.max(0,back()-shell-z0),z2=Math.min(16,back()+z+shell-z0);
                if(x1<x2&&z1<z2)data.setRegion(x1,bottom()-shell,z1,x2,bottom()+y+shell,z2,block);
            }
        };
    }
}

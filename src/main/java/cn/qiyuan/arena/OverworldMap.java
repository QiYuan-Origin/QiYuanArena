package cn.qiyuan.arena;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.WorldInfo;

/** Disposable, land-only match world with one biome and a square border. */
record OverworldMap(int size,String biomeKey,boolean flat) {
    static final int FLOOR_SIZE=128, SURFACE_Y=79, DIG_DEPTH=90;
    static final int FOUNDATION_Y=SURFACE_Y-DIG_DEPTH;
    private static final String FLOOR_PREFIX="ow-"+FLOOR_SIZE+"-flat-";
    private static final List<String> FLOORS=List.of("plains","mushroom_fields");
    OverworldMap(int size,String biomeKey){this(size,biomeKey,false);}
    static List<String> floorIds(){return FLOORS.stream().map(key->floor(key).id()).toList();}
    static OverworldMap floor(String biome){return new OverworldMap(FLOOR_SIZE,biome,true);}
    OverworldMap cycleFloor(boolean reverse){
        if(!flat)throw new IllegalStateException("当前地图不是大型地板。");
        return floor(FLOORS.get(Math.floorMod(FLOORS.indexOf(biomeKey)+(reverse?-1:1),FLOORS.size())));
    }
    String surfaceTitle(){return flat&&biomeKey.equals("plains")?"平原":biomeTitle(biomeKey);}
    private static final Pattern ID=Pattern.compile("ow-(64|128|256|512)-([a-z_]+)");
    private static final List<Integer> SIZES=List.of(64,128,256,512);
    private static final List<String> ORDER=List.of("plains","snowy_plains","mushroom_fields","desert");
    private static final Map<String,String> BIOMES=Map.of(
            "plains","草原","snowy_plains","雪地","mushroom_fields","蘑菇岛","desert","沙漠");

    OverworldMap {
        if(flat&&(size!=FLOOR_SIZE||biomeKey==null||!FLOORS.contains(biomeKey)))throw new IllegalArgumentException("大型地板类型无效。");
        if(!SIZES.contains(size)||biomeKey==null||!BIOMES.containsKey(biomeKey))throw new IllegalArgumentException("主世界地图尺寸或群系无效。");
    }
    static OverworldMap parse(String id){
        if(id==null)return null;
        if(id.startsWith(FLOOR_PREFIX)){
            String key=id.substring(FLOOR_PREFIX.length());
            return FLOORS.contains(key)?floor(key):null;
        }
        var match=ID.matcher(id);
        return match.matches()&&BIOMES.containsKey(match.group(2))?new OverworldMap(Integer.parseInt(match.group(1)),match.group(2)):null;
    }
    String id(){return (flat?FLOOR_PREFIX:"ow-"+size+"-")+biomeKey;}
    String title(){return (flat?"大型地板 · ":"主世界 · ")+surfaceTitle()+" · "+size+"×"+size;}
    static String biomeTitle(String biomeKey){return BIOMES.getOrDefault(biomeKey,biomeKey);}
    static List<String> biomes(){return ORDER;}
    static List<Integer> sizes(Player p){return p!=null&&p.hasPermission("arena.admin")?SIZES:SIZES.subList(0,2);}
    boolean allowed(Player p){return !adminOnly()||p!=null&&p.hasPermission("arena.admin");}
    boolean adminOnly(){return size>=256;}
    static boolean allowed(String id,Player p){var map=parse(id);return map==null?id==null||!id.startsWith("ow-"):map.allowed(p);}
    ArenaBounds bounds(int minHeight,int maxHeight){
        int bottom=flat?FOUNDATION_Y+1:minHeight;
        return new ArenaBounds(true,0,0,size/2D,bottom,maxHeight-1,true,bottom,maxHeight-1,false);
    }

    World createWorld(String name,long seed){
        Biome biome=RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(NamespacedKey.minecraft(biomeKey));
        if(biome==null)throw new IllegalStateException("主世界群系不存在："+biomeKey);
        BiomeProvider provider=new BiomeProvider(){
            @Override public Biome getBiome(WorldInfo info,int x,int y,int z){return biome;}
            @Override public List<Biome> getBiomes(WorldInfo info){return List.of(biome);}
        };
        // The generator works only on ChunkData, including when Paper uses parallel workers.
        World world=new WorldCreator(name).environment(World.Environment.NORMAL).type(WorldType.NORMAL).seed(seed)
                .generator(new ArenaLandGenerator(this,seed)).biomeProvider(provider).generateStructures(false).createWorld();
        if(world==null)throw new IllegalStateException("无法生成主世界地图。");
        WorldBorder border=world.getWorldBorder();
        border.setCenter(0,0);border.setSize(size);border.setWarningDistance(0);border.setDamageBuffer(0);
        return world;
    }

    record Cell(int x,int z){}
    record Spawn(UUID member,int team,Cell cell){}

    Cell teamAnchor(int team,int teams){
        double angle=Math.PI*2*team/teams;
        return new Cell((int)Math.round(Math.cos(angle)*size/4D),(int)Math.round(Math.sin(angle)*size/4D));
    }

    /** Allocate distinct columns to the complete roster. */
    List<Spawn> plan(Map<UUID,Integer> roster,int teams){
        var anchors=new ArrayList<Cell>();
        for(int team=0;team<teams;team++){
            anchors.add(teamAnchor(team,teams));
        }
        var occupied=new HashSet<>(anchors);
        int spacing=roster.size()>size*size/8?1:2;
        List<Spawn> result=new ArrayList<>();
        for(int team=0;team<teams;team++){
            int teamIndex=team;
            var members=roster.entrySet().stream().filter(e->e.getValue()==teamIndex).map(Map.Entry::getKey).toList();
            for(int index=0;index<members.size();index++){
                Cell cell=index==0?anchors.get(team):nextCell(anchors.get(team),occupied,spacing);
                result.add(new Spawn(members.get(index),team,cell));
            }
        }
        return result;
    }
    private Cell nextCell(Cell anchor,Set<Cell> occupied,int spacing){
        for(int radius=spacing;radius<size;radius+=spacing){
            for(int dx=-radius;dx<=radius;dx+=spacing)for(int dz=-radius;dz<=radius;dz+=spacing){
                if(Math.max(Math.abs(dx),Math.abs(dz))!=radius)continue;
                Cell cell=new Cell(anchor.x()+dx,anchor.z()+dz);
                if(inside(cell)&&occupied.add(cell))return cell;
            }
        }
        throw new IllegalArgumentException("主世界地图内没有足够的独立出生位置，请扩大地图尺寸。");
    }
    private boolean inside(Cell cell){return cell.x()>=-size/2+1&&cell.x()<size/2-1&&cell.z()>=-size/2+1&&cell.z()<size/2-1;}

    CompletableFuture<Void> prepareChunks(World world,List<Spawn> plan,boolean monsterMatch){
        Set<Cell> chunks=new HashSet<>();
        chunks.add(new Cell(0,0));
        for(Spawn spawn:plan){
            Cell point=spawn.cell();
            // The natural-footing search needs at most three blocks in each direction.
            for(int cx=(point.x()-3)>>4;cx<=(point.x()+3)>>4;cx++)
                for(int cz=(point.z()-3)>>4;cz<=(point.z()+3)>>4;cz++)chunks.add(new Cell(cx,cz));
        }
        // Monster teams do not have a player UUID in the opening roster.
        if(monsterMatch)for(int team=0;team<2;team++){
            Cell point=teamAnchor(team,2);
            for(int x=(point.x()-9)>>4;x<=(point.x()+9)>>4;x++)
                for(int z=(point.z()-9)>>4;z<=(point.z()+9)>>4;z++)chunks.add(new Cell(x,z));
        }
        var futures=chunks.stream().map(c->world.getChunkAtAsync(c.x(),c.z(),true)).toArray(CompletableFuture<?>[]::new);
        return CompletableFuture.allOf(futures);
    }

    void spawnLocations(Room room,World world,List<Spawn> plan){
        var used=new HashSet<Cell>();
        var reserved=new HashSet<Cell>();
        for(Spawn spawn:plan)reserved.add(spawn.cell());
        room.matchSpawns.clear();room.overworldSpawns.clear();
        for(Spawn spawn:plan){
            if(!room.members.containsKey(spawn.member()))continue;
            var location=safeSpawn(world,spawn.cell(),used,reserved);
            used.add(new Cell(location.getBlockX(),location.getBlockZ()));
            var coordinates=Maps.coordinates(location);
            room.overworldSpawns.put(spawn.member(),coordinates);
            room.matchSpawns.putIfAbsent(spawn.team(),coordinates);
        }
        if(room.monsters!=null)for(int team=0;team<2;team++){
            if(room.matchSpawns.containsKey(team))continue;
            Location location=safeSpawn(world,teamAnchor(team,2),used,reserved);
            room.matchSpawns.put(team,Maps.coordinates(location));
            used.add(new Cell(location.getBlockX(),location.getBlockZ()));
        }
        // Spectators start above the centre of the arena.
        int y=Math.min(world.getMaxHeight()-2,world.getHighestBlockYAt(0,0,HeightMap.MOTION_BLOCKING)+8);
        room.matchSpawns.put(-1,Maps.coordinates(new Location(world,.5,y,.5)));
    }

    private Location safeSpawn(World world,Cell origin,Set<Cell> used,Set<Cell> reserved){
        for(int radius=0;radius<=3;radius++){
            for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
                if(Math.max(Math.abs(dx),Math.abs(dz))!=radius)continue;
                Cell cell=new Cell(origin.x()+dx,origin.z()+dz);
                if(!inside(cell)||used.contains(cell)||!cell.equals(origin)&&reserved.contains(cell))continue;
                int y=world.getHighestBlockYAt(cell.x(),cell.z(),HeightMap.MOTION_BLOCKING_NO_LEAVES)+1;
                // One snow layer has an empty collision shape. Stand on its supporting grass.
                if(world.getBlockAt(cell.x(),y-1,cell.z()).getType()==Material.SNOW)y--;
                var location=point(world,cell,y);
                try{Maps.validateLocation(world,Maps.coordinates(location),true);return location;}
                catch(IllegalArgumentException unsafe){/* Search neighbouring natural surfaces first. */}
            }
        }
        // Preserve the surface palette if another plugin obstructed the spawn.
        int top=world.getHighestBlockYAt(origin.x(),origin.z(),HeightMap.MOTION_BLOCKING);
        if(world.getBlockAt(origin.x(),top,origin.z()).getType()==Material.SNOW)top--;
        int spawnY=Math.clamp(top+1,world.getMinHeight()+1,world.getMaxHeight()-2);
        if(biomeKey.equals("snowy_plains")){
            world.getBlockAt(origin.x(),spawnY-1,origin.z()).setBlockData(Bukkit.createBlockData("minecraft:grass_block[snowy=true]"),false);
            world.getBlockAt(origin.x(),spawnY,origin.z()).setType(Material.SNOW,false);
        }else{
            world.getBlockAt(origin.x(),spawnY-1,origin.z()).setType(ArenaLandGenerator.surface(biomeKey),false);
            world.getBlockAt(origin.x(),spawnY,origin.z()).setType(Material.AIR,false);
        }
        world.getBlockAt(origin.x(),spawnY+1,origin.z()).setType(Material.AIR,false);
        Location location=point(world,origin,spawnY);
        Maps.validateLocation(world,Maps.coordinates(location),true);
        return location;
    }
    private static Location point(World world,Cell cell,int y){
        double x=cell.x()+.5,z=cell.z()+.5;
        float yaw=(float)Math.toDegrees(Math.atan2(x,-z));
        return new Location(world,x,y,z,yaw,0);
    }
}

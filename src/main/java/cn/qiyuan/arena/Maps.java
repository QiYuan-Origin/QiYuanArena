package cn.qiyuan.arena;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.util.BoundingBox;

final class Maps {
    private final ArenaPlugin plugin;
    final SanctuaryFountain fountain = new SanctuaryFountain();
    private final ExecutorService io = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("Arena-map-io").factory());
    final Map<UUID,String> editors = new HashMap<>();
    record ToolState(org.bukkit.inventory.ItemStack[] items,int selected) { }
    final Map<UUID,ToolState> tools = new HashMap<>();
    final Set<String> publishing = new HashSet<>();
    private final Set<World> preparingWorlds=Collections.newSetFromMap(new IdentityHashMap<>());
    Maps(ArenaPlugin plugin) { this.plugin = plugin; }
    Set<String> names() {
        var section = plugin.files.maps.getConfigurationSection("maps");
        return section == null ? Set.of() : section.getKeys(false);
    }
    Path templates() { return plugin.getDataFolder().toPath().resolve("templates").toAbsolutePath().normalize(); }
    String key(String id) { return "maps." + FilesConfig.id(id); }
    boolean published(String id) { return names().contains(id) && plugin.files.maps.getBoolean(key(id)+".published"); }
    void create(Player p, String name) {
        name = FilesConfig.id(name);
        if (names().contains(name)) throw new IllegalArgumentException("地图已存在。");
        if (plugin.games.room(p) != null || editors.containsKey(p.getUniqueId())) throw new IllegalArgumentException("请先退出当前房间或编辑。");
        World w = new WorldCreator("arena_edit_"+name).generator(new ChunkGenerator() {
            @Override public boolean shouldGenerateNoise(){return false;}
            @Override public boolean shouldGenerateSurface(){return false;}
            @Override public boolean shouldGenerateCaves(){return false;}
            @Override public boolean shouldGenerateDecorations(){return false;}
            @Override public boolean shouldGenerateMobs(){return false;}
            @Override public boolean shouldGenerateStructures(){return false;}
        }).generateStructures(false).createWorld();
        if (w == null) throw new IllegalStateException("无法创建地图世界。");
        for (int x=-2;x<=2;x++) for(int z=-2;z<=2;z++) w.getBlockAt(x,64,z).setType(Material.STONE);
        w.setSpawnLocation(0,65,0);
        plugin.files.maps.set(key(name)+".world",w.getName()); plugin.files.maps.set(key(name)+".environment",w.getEnvironment().name());plugin.files.maps.set(key(name)+".published",false);
        plugin.files.save("maps.yml",plugin.files.maps); edit(p,name);
    }
    void importWorld(String name, String world) {
        importWorld(name,world,null);
    }
    void importWorld(String name, String world, World.Environment requestedEnvironment) {
        name = FilesConfig.id(name);
        if (names().contains(name)) throw new IllegalArgumentException("地图已存在。");
        if (world.startsWith("arena_match_")) throw new IllegalArgumentException("不能导入比赛副本世界。");
        World w = Bukkit.getWorld(world);
        if (names().stream().anyMatch(id -> world.equals(plugin.files.maps.getString(key(id)+".world")))) throw new IllegalArgumentException("该世界已登记为地图。");
        if(w==null){
            Path folder;
            try{folder=existingWorld(Bukkit.getWorldContainer().toPath(),world);}
            catch(IOException e){throw new IllegalArgumentException("世界目录无效：请把含 level.dat 的完整 Java 地图放入服务器世界目录。",e);}
            World.Environment environment=requestedEnvironment==null?existingEnvironment(folder):requestedEnvironment;
            w=new WorldCreator(world).environment(environment).createWorld();
        }else if(requestedEnvironment!=null&&requestedEnvironment!=w.getEnvironment())throw new IllegalArgumentException("指定维度与已加载世界不一致。");
        if(w==null)throw new IllegalStateException("地图世界无法加载。");
        plugin.files.maps.set(key(name)+".world",w.getName());plugin.files.maps.set(key(name)+".environment",w.getEnvironment().name()); plugin.files.maps.set(key(name)+".published",false); plugin.files.save("maps.yml",plugin.files.maps);
    }
    World source(String id) {
        if (!names().contains(id)) throw new IllegalArgumentException("地图不存在。");
        String name = plugin.files.maps.getString(key(id)+".world","");
        World w = Bukkit.getWorld(name);
        if (w==null) {
            try{existingWorld(Bukkit.getWorldContainer().toPath(),name);}
            catch(IOException e){throw new IllegalStateException("地图原世界不存在或目录无效，不会自动生成替代世界。",e);}
            w = new WorldCreator(name).environment(World.Environment.valueOf(plugin.files.maps.getString(key(id)+".environment","NORMAL"))).createWorld();
        }
        if (w==null) throw new IllegalStateException("地图世界无法加载。");
        return w;
    }
    void edit(Player p, String id) {
        if (plugin.games.room(p)!=null || editors.containsKey(p.getUniqueId())) throw new IllegalArgumentException("请先退出当前房间或编辑。");
        if(publishing.contains(id))throw new IllegalArgumentException("地图正在发布，请稍后再编辑。");
        World w=source(id); fountain.attach(w); plugin.states.capture(p); editors.put(p.getUniqueId(),id);
        p.teleport(w.getSpawnLocation()); p.setGameMode(GameMode.CREATIVE); toolkit(p,0);
    }
    void toolkit(Player p, int page) {
        if (!editors.containsKey(p.getUniqueId())) throw new IllegalArgumentException("工具包只能在地图编辑中获取。");
        p.closeInventory();
        tools.computeIfAbsent(p.getUniqueId(),key->new ToolState(Games.cloneItems(p.getInventory().getContents()),p.getInventory().getHeldItemSlot()));
        p.getInventory().clear();
        if(page==0) {
            p.getInventory().setItem(0,plugin.menus.tool("设置出生点","team",Material.WHITE_BANNER));
            p.getInventory().setItem(1,plugin.menus.tool("设置观战位置","spectator",Material.ENDER_EYE));
        } else for(int i=0;i<8;i++) p.getInventory().setItem(i,plugin.menus.tool(Room.teamName(i)+"出生点","spawn:"+i,Material.WHITE_BANNER));
        p.getInventory().setItem(8,plugin.menus.tool(page==0?"关闭工具包":"返回","back:"+page,Material.ARROW));
        p.getInventory().setHeldItemSlot(0);
    }
    void useTool(Player p,String action) {
        String id=editors.get(p.getUniqueId()); if(id==null)return;
        if(action.equals("team"))toolkit(p,1);
        else if(action.equals("back:1"))toolkit(p,0);
        else if(action.equals("back:0"))closeTools(p);
        else {
            if (!p.getWorld().equals(source(id))) throw new IllegalArgumentException("请在当前编辑地图内设置。");
            String path=action.equals("spectator")?"spectator":"spawns."+action.substring(6);
            plugin.files.maps.set(key(id)+"."+path,coordinates(p.getLocation()));
            plugin.files.maps.set(key(id)+".published",false); plugin.files.save("maps.yml",plugin.files.maps);
            plugin.text.ok(p,"点位已保存；修改后请重新发布地图。");
        }
    }
    void closeTools(Player p){ToolState state=tools.remove(p.getUniqueId());if(state!=null){p.getInventory().setContents(state.items());p.getInventory().setHeldItemSlot(state.selected());}}
    void exit(Player p) { if(!editors.containsKey(p.getUniqueId()))throw new IllegalArgumentException("你未在地图编辑中。");closeTools(p); plugin.states.restore(p); editors.remove(p.getUniqueId()); }
    boolean valid(String id,int teams) {
        if(PitMap.KEY.equals(id))return teams==2;
        if(OverworldMap.parse(id)!=null)return teams>=2&&teams<=8;
        if(teams<2||teams>8||!published(id)||!templateReady(templates().resolve(id)))return false;
        for(int i=0;i<teams;i++)if(!point(plugin.files.maps.get(key(id)+".published-spawns."+i)))return false;
        return point(plugin.files.maps.get(key(id)+".published-spectator"));
    }
    void publish(Player p,String id) {
        if(publishing.contains(id))throw new IllegalArgumentException("地图正在发布。");
        if(plugin.games.rooms.values().stream().anyMatch(r->r.map.equals(id)&&!r.waiting()))throw new IllegalArgumentException("该地图仍有比赛进行，请在对局结束后发布。");
        World w=source(id);
        if(!w.getPlayers().isEmpty())throw new IllegalArgumentException("请让所有玩家退出地图编辑世界后再发布。");
        for(int i=0;i<2;i++)if(!point(plugin.files.maps.get(key(id)+".spawns."+i)))throw new IllegalArgumentException("至少需要两队有效出生点，每个点位必须是五个有限数值。");
        var spawns=plugin.files.maps.getConfigurationSection(key(id)+".spawns");
        if(spawns!=null)for(String team:spawns.getKeys(false)){
            if(!team.matches("[0-7]")||!point(spawns.get(team)))throw new IllegalArgumentException("队伍出生点格式无效。");
            validateLocation(w,spawns.getDoubleList(team),true);
        }
        if(!point(plugin.files.maps.get(key(id)+".spectator")))throw new IllegalArgumentException("缺少有效观战位置，每个点位必须是五个有限数值。");
        validateLocation(w,plugin.files.maps.getDoubleList(key(id)+".spectator"),false);
        Path src=w.getWorldFolder().toPath();
        if(!Bukkit.unloadWorld(w,true))throw new IllegalStateException("无法保存并卸载模板世界。");
        plugin.files.maps.set(key(id)+".published",false); plugin.files.save("maps.yml",plugin.files.maps);
        publishing.add(id);
        CompletableFuture.runAsync(()->{
            try { Path temp=templates().resolve(id+"-"+UUID.randomUUID()); copy(src,temp); remove(templates().resolve(id),templates()); Files.move(temp,templates().resolve(id)); }
            catch(IOException e){throw new CompletionException(e);}
        },io).whenComplete((v,err)->sync(()->{
            publishing.remove(id);
            if(err!=null){plugin.getLogger().severe(err.toString());plugin.text.error(p,"发布失败，原世界已保存。");return;}
            var section=plugin.files.maps.getConfigurationSection(key(id)+".spawns");
            plugin.files.maps.set(key(id)+".published-spawns",null);
            if(section!=null)for(String t:section.getKeys(false))plugin.files.maps.set(key(id)+".published-spawns."+t,section.get(t));
            plugin.files.maps.set(key(id)+".published-spectator",plugin.files.maps.get(key(id)+".spectator"));
            plugin.files.maps.set(key(id)+".published",true);plugin.files.save("maps.yml",plugin.files.maps);for(Room r:plugin.games.rooms.values())if(r.waiting()&&r.map.equals(id))plugin.games.changed(r);plugin.text.ok(p,"地图已发布。");
        }));
    }
    void cloneFor(Room room, java.util.function.Consumer<World> done, java.util.function.Consumer<Throwable> failed) {
        String name="arena_match_"+UUID.randomUUID().toString().replace("-","");
        Path target=Bukkit.getWorldContainer().toPath().toAbsolutePath().resolve(name);
        if(PitMap.active(room)!=PitMap.KEY.equals(room.map)){
            failed.accept(new IllegalArgumentException("卡坑需要使用专属地图。"));
            return;
        }
        OverworldMap generated=OverworldMap.parse(room.map);
        if(generated!=null||PitMap.active(room)){createGenerated(room,generated,name,target,done,failed);return;}
        Path source=templates().resolve(room.map);
        String environment=plugin.files.maps.getString(key(room.map)+".environment","NORMAL");
        var owned=new java.util.concurrent.atomic.AtomicBoolean();
        CompletableFuture.runAsync(()->{
            try{
                Files.createDirectory(target);
                owned.set(true);
                copy(source,target);
            }catch(IOException e){throw new CompletionException(e);}
        },io).whenComplete((v,err)->sync(()->completeClone(err,()->{
            World w=new WorldCreator(name).environment(World.Environment.valueOf(environment)).generateStructures(false).createWorld();
            if(w==null)throw new IllegalStateException("Cannot create instance");
            configureInstance(w);
            fountain.attach(w);
            done.accept(w);
        },failure->{
            // After handoff, Games must move the players out before unloading the instance.
            try{
                if(owned.get()){
                    World partial=Bukkit.getWorld(name);
                    if(partial==null)discardInstanceFiles(target);
                    else if(partial!=room.world)dispose(partial);
                }
            }catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
            failed.accept(failure);
        })));
    }
    private record Generated(World world,java.util.function.Supplier<CompletableFuture<Void>> prepare,Runnable spawns){}
    private static Generated generate(Room room,OverworldMap map,String name){
        if(PitMap.active(room)){
            PitMap pit=Objects.requireNonNull(room.pit,"卡坑地图尺寸缺失。");
            var plan=pit.plan(room);
            World world=pit.createWorld(name,plan);
            return new Generated(world,()->pit.prepareChunks(world),()->pit.spawnLocations(room,world,plan));
        }
        var plan=map.plan(room.members,room.teams);
        World world=map.createWorld(name,room.overworldSeed);
        return new Generated(world,()->map.prepareChunks(world,plan,room.monsters!=null),
                ()->map.spawnLocations(room,world,plan));
    }
    private void createGenerated(Room room,OverworldMap map,String name,Path target,java.util.function.Consumer<World> done,java.util.function.Consumer<Throwable> failed){
        int generation=room.generation;
        boolean owned=false;
        try{
            Files.createDirectory(target);owned=true;
            Generated generated=generate(room,map,name);
            World world=generated.world();
            // Keep the pending world separate until the spawn points are safe and complete.
            preparingWorlds.add(world);
            configureInstance(world);
            generated.prepare().get().whenComplete((v,error)->sync(()->{
                preparingWorlds.remove(world);
                if(!plugin.games.currentRound(room,generation)||room.state!=Room.State.COPYING){
                    if(Bukkit.getWorld(world.getUID())==world)dispose(world);
                    return;
                }
                completeClone(error,()->{
                    generated.spawns().run();
                    done.accept(world);
                },failure->{
                    try{if(room.world!=world)dispose(world);}
                    catch(RuntimeException cleanup){failure.addSuppressed(cleanup);}
                    failed.accept(failure);
                });
            }));
        }catch(IOException|RuntimeException error){
            if(owned){
                try{
                    World partial=Bukkit.getWorld(name);
                    if(partial==null)discardInstanceFiles(target);
                    else if(partial!=room.world){preparingWorlds.remove(partial);dispose(partial);}
                }catch(RuntimeException cleanup){error.addSuppressed(cleanup);}
            }
            failed.accept(error);
        }
    }
    private static void configureInstance(World world){
        world.setAutoSave(false);
        if(!world.setGameRule(GameRules.IMMEDIATE_RESPAWN,true))throw new IllegalStateException("Cannot enable immediate respawn");
    }
    static void completeClone(Throwable copyError,Runnable loadAndStart,java.util.function.Consumer<Throwable> failed){
        if(copyError!=null){failed.accept(copyError);return;}
        // The scheduler runs after the copy future has completed, so it must handle its own failures.
        try{loadAndStart.run();}
        catch(RuntimeException error){failed.accept(error);}
    }
    Location location(Room room,int team) {
        String path=team<0?"published-spectator":"published-spawns."+team;
        List<Double> data=room.matchSpawns.getOrDefault(team,plugin.files.maps.getDoubleList(key(room.map)+"."+path));
        if(data.size()!=5)throw new IllegalStateException("地图点位缺失。");
        return new Location(room.world,data.get(0),data.get(1),data.get(2),data.get(3).floatValue(),data.get(4).floatValue());
    }
    static List<Double> coordinates(Location l){return List.of(l.getX(),l.getY(),l.getZ(),(double)l.getYaw(),(double)l.getPitch());}
    static boolean point(Object value){
        if(!(value instanceof List<?> list)||list.size()!=5)return false;
        for(Object coordinate:list)if(!(coordinate instanceof Number number)||!Double.isFinite(number.doubleValue()))return false;
        return true;
    }
    static boolean templateReady(Path path){
        if(Files.isSymbolicLink(path)||!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)||!Files.isRegularFile(path.resolve("level.dat"),LinkOption.NOFOLLOW_LINKS))return false;
        for(String region:List.of("region","DIM-1/region","DIM1/region")){
            Path folder=path.resolve(region);if(Files.isSymbolicLink(folder))return false;
            if(!Files.isDirectory(folder,LinkOption.NOFOLLOW_LINKS))continue;
            try(var files=Files.list(folder)){if(files.anyMatch(file->file.getFileName().toString().matches("r\\.-?\\d+\\.-?\\d+\\.mca")&&Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)))return true;}
            catch(IOException e){return false;}
        }
        return false;
    }
    static Path existingWorld(Path container,String name)throws IOException{
        if(name==null||name.isBlank()||name.contains("/")||name.contains("\\")||name.contains(":"))throw new IOException("Invalid world name");
        Path root=container.toAbsolutePath().normalize(),folder=root.resolve(name).normalize();
        if(!root.equals(folder.getParent())||Files.isSymbolicLink(folder)||!Files.isDirectory(folder,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid world directory");
        Path real=folder.toRealPath();
        if(!root.toRealPath().equals(real.getParent())||!Files.isRegularFile(real.resolve("level.dat"),LinkOption.NOFOLLOW_LINKS))throw new IOException("Missing level.dat or redirected world");
        return real;
    }
    static World.Environment existingEnvironment(Path folder){
        if(!Files.isDirectory(folder.resolve("region"))){
            if(Files.isDirectory(folder.resolve("DIM-1/region"))&&!Files.isDirectory(folder.resolve("DIM1/region")))return World.Environment.NETHER;
            if(Files.isDirectory(folder.resolve("DIM1/region"))&&!Files.isDirectory(folder.resolve("DIM-1/region")))return World.Environment.THE_END;
        }
        return World.Environment.NORMAL;
    }
    static void validateLocation(World world,List<Double> point,boolean spawn){
        double x=point.get(0),y=point.get(1),z=point.get(2);
        if(Math.abs(x)>29_999_984||Math.abs(z)>29_999_984||y<world.getMinHeight()||y+1.8>world.getMaxHeight()||!world.getWorldBorder().isInside(new Location(world,x,y,z)))throw new IllegalArgumentException("地图点位超出世界高度或边界。");
        for(int cx=((int)Math.floor(x-.3))>>4;cx<=((int)Math.floor(x+.3))>>4;cx++)for(int cz=((int)Math.floor(z-.3))>>4;cz<=((int)Math.floor(z+.3))>>4;cz++)if(!world.loadChunk(cx,cz,false))throw new IllegalArgumentException("地图点位所在区块不存在，不会自动生成替代地形。");
        if(!spawn)return;
        // Query the native standing-player volume, then require a persistent block collision surface below.
        BoundingBox body=new BoundingBox(x-.3,y+1.0e-5,z-.3,x+.3,y+1.8,z+.3);
        if(world.hasCollisionsIn(body))throw new IllegalArgumentException("出生点没有足够站立空间。");
        BoundingBox support=new BoundingBox(x-.3,y-.0625,z-.3,x+.3,y-1.0e-5,z+.3);
        if(!blockCollision(world,support))throw new IllegalArgumentException("出生点脚下没有可站立的碰撞面。");
        for(int bx=(int)Math.floor(x-.3);bx<=(int)Math.floor(x+.3);bx++)for(int by=(int)Math.floor(y-.0625);by<=(int)Math.floor(y+1.8);by++)for(int bz=(int)Math.floor(z-.3);bz<=(int)Math.floor(z+.3);bz++){
            var block=world.getBlockAt(bx,by,bz);Material type=block.getType();
            boolean fire=type==Material.CAMPFIRE||type==Material.SOUL_CAMPFIRE;
            if(block.isLiquid()||Set.of(Material.FIRE,Material.SOUL_FIRE,Material.CACTUS,Material.MAGMA_BLOCK,Material.SWEET_BERRY_BUSH,Material.WITHER_ROSE,Material.POWDER_SNOW).contains(type)||fire&&block.getBlockData() instanceof org.bukkit.block.data.Lightable light&&light.isLit())throw new IllegalArgumentException("出生点接触液体或危险方块。");
        }
    }
    static boolean blockCollision(World world,BoundingBox box){
        // Shapes are block-local; include the block below because fences/walls extend above their cell.
        for(int x=(int)Math.floor(box.getMinX());x<=(int)Math.floor(box.getMaxX());x++)for(int y=Math.max(world.getMinHeight(),(int)Math.floor(box.getMinY())-1);y<=Math.min(world.getMaxHeight()-1,(int)Math.floor(box.getMaxY()));y++)for(int z=(int)Math.floor(box.getMinZ());z<=(int)Math.floor(box.getMaxZ());z++){
            for(BoundingBox shape:world.getBlockAt(x,y,z).getCollisionShape().getBoundingBoxes())if(shape.clone().shift(x,y,z).overlaps(box))return true;
        }
        return false;
    }
    void dispose(World w) {
        if(w==null)return;
        if(!w.getPlayers().isEmpty()) { plugin.getLogger().warning("Instance retained because players remain: "+w.getName());return; }
        Path path=w.getWorldFolder().toPath().toAbsolutePath();
        if(!w.getName().startsWith("arena_match_") || !Bukkit.unloadWorld(w,false))return;
        discardInstanceFiles(path);
    }
    private void discardInstanceFiles(Path path){
        Path root=Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
        if(!root.equals(path.normalize().getParent())||!path.getFileName().toString().startsWith("arena_match_"))return;
        CompletableFuture.runAsync(()->{try{remove(path,root);}catch(IOException e){plugin.getLogger().severe(e.toString());}},io);
    }
    void sync(Runnable action) { if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,action); }
    void close() {
        for(World pending:new ArrayList<>(preparingWorlds)){
            try{dispose(pending);}catch(RuntimeException failure){plugin.getLogger().warning(failure.toString());}
        }
        preparingWorlds.clear();io.shutdown();
    }
    static void copy(Path source,Path target) throws IOException {
        if(!Files.isDirectory(source))throw new IOException("Missing template: "+source);
        Files.createDirectories(target);
        try(var paths=Files.walk(source)) {
            for(Path p:paths.toList()) {
                if(Files.isSymbolicLink(p))throw new IOException("Symlink in template");
                String file=p.getFileName().toString();
                if(Set.of("uid.dat","session.lock","playerdata","stats","advancements").contains(file))continue;
                Path relative=source.relativize(p);
                if(relative.iterator().hasNext() && Set.of("playerdata","stats","advancements").contains(relative.getName(0).toString()))continue;
                Path dest=target.resolve(relative);
                if(Files.isDirectory(p))Files.createDirectories(dest);else Files.copy(p,dest,StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
    static void remove(Path path,Path parent) throws IOException {
        Path absolute=path.toAbsolutePath().normalize(), root=parent.toAbsolutePath().normalize();
        if(!absolute.startsWith(root)||absolute.equals(root))throw new IOException("Invalid cleanup path");
        if(!Files.exists(absolute))return;
        try(var stream=Files.walk(absolute)){for(Path p:stream.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
}

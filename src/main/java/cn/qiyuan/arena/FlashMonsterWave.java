package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.event.entity.CreatureSpawnEvent;

/** All live entities, pending spawns and delayed effects belong to this round only. */
final class FlashMonsterWave {
    private static final int SPAWN_BATCH=4, MAX_ACTIVE=48;
    private final Room room;
    private final ArenaPlugin plugin;
    private final UUID scopeId=UUID.randomUUID();
    private final List<ArrayDeque<EntityType>> pending;
    private final Map<UUID,Mob> live=new LinkedHashMap<>();
    // Summoned fighters inherit a side but never consume a roster slot or delay victory.
    private final Map<UUID,Mob> summons=new LinkedHashMap<>();
    private final Map<UUID,Integer> sides=new HashMap<>();
    private final Map<UUID,Integer> effects=new HashMap<>();
    private final int[] active=new int[2];
    private int tick,preferred=1;
    private final int[] sequence=new int[2],failed=new int[2];
    private final Location[] bases=new Location[2];
    private final Set<Long> tickets=new HashSet<>();
    private static final int[] HEIGHTS={0,1,-1,2,-2,3,-3};
    private static final List<Offset> CELLS=spawnCells();
    FlashMonsterWave(ArenaPlugin plugin,Room room){
        this.plugin=plugin;
        this.room=room;
        pending=List.of(room.monsters.side(true).order(),room.monsters.side(false).order());
        for(int team=0;team<2;team++)bases[team]=plugin.maps.location(room,team).clone();
        World world=room.world;
        world.setGameRule(GameRules.ADVANCE_TIME,false);
        world.setGameRule(GameRules.SPAWN_MOBS,false);
        world.setTime(18000);
    }
    int remaining(int team){return active[team]+pending.get(team).size();}
    int remaining(){return remaining(1);}
    UUID scopeId(){return scopeId;}
    boolean owns(Entity entity){
        return entity!=null&&(live.containsKey(entity.getUniqueId())||summons.containsKey(entity.getUniqueId()));
    }
    void inherit(Entity child){
        if(child==null||child.getWorld()!=room.world||owns(child))return;
        Entity owner=ownerOf(child);
        if(owner==null||owner.getWorld()!=room.world||owner instanceof Player)return;
        int side=sideOf(owner);
        if(side<0)return;
        if(child instanceof Vex vex){
            summons.put(vex.getUniqueId(),vex);
            sides.put(vex.getUniqueId(),side);
            if(vex.getTarget()!=null&&!validTarget(vex,vex.getTarget()))vex.setTarget(null);
        }else effects.put(child.getUniqueId(),side);
    }
    private static Entity ownerOf(Entity entity){
        if(entity instanceof Vex vex)return vex.getSummoner();
        if(entity instanceof EvokerFangs fangs)return fangs.getOwner();
        if(entity instanceof AreaEffectCloud cloud&&cloud.getSource() instanceof Entity source)return source;
        if(entity instanceof Projectile shot&&shot.getShooter() instanceof Entity source)return source;
        if(entity instanceof TNTPrimed tnt)return tnt.getSource();
        return null;
    }
    static int memberSide(Map<UUID,Integer> members,Set<UUID> exited,UUID id){
        return exited.contains(id)?-1:members.getOrDefault(id,-1);
    }
    void trackEffect(Entity entity,UUID ownerId){
        Integer team=sides.get(ownerId);
        if(team==null)team=effects.get(ownerId);
        if(entity!=null&&team!=null&&!owns(entity))effects.put(entity.getUniqueId(),team);
    }
    int sideOf(Entity entity){
        // Resolve cached ownership first. Vex.getSummoner() can disappear when its caster dies.
        for(int depth=0;entity!=null&&depth<8&&entity.getWorld()==room.world;depth++){
            UUID id=entity.getUniqueId();
            if(entity instanceof Player)return memberSide(room.members,room.exited,id);
            Integer side=sides.get(id);
            if(side==null)side=effects.get(id);
            if(side!=null)return side;
            entity=ownerOf(entity);
        }
        return -1;
    }
    static int battleResult(Room room,int friends,int opponents){
        // Temporary summons fight for their side without keeping a defeated roster alive.
        if(friends>0&&opponents>0)return -2;
        Set<Integer> teams=new HashSet<>();
        for(UUID id:room.alive){
            int side=memberSide(room.members,room.exited,id);
            if(side>=0)teams.add(side);
            if(teams.size()==2)return -2;
        }
        return result(teams.contains(0)?1:0,friends,opponents+(teams.contains(1)?1:0));
    }
    int battleResult(){return battleResult(room,remaining(0),remaining(1));}
    static boolean enemies(int source,int target){
        return source==0&&target==1||source==1&&target==0;
    }
    boolean validTarget(Entity target){
        return target instanceof Player p&&room.alive.contains(p.getUniqueId())&&p.getWorld()==room.world
                &&!p.isDead()&&p.getGameMode()!=GameMode.SPECTATOR;
    }
    boolean validTarget(Entity source,Entity target){
        return target!=null&&target.isValid()&&!target.isDead()&&(owns(target)||validTarget(target))
                &&enemies(sideOf(source),sideOf(target));
    }
    static int result(int humans,int allies,int enemies){
        if(enemies==0)return humans+allies>0?0:-1;
        return humans+allies==0?1:-2;
    }
    static int nextSide(int preferred,int left,int right,int friends,int foes,int cap){
        if(cap>0&&friends+foes>=cap||left+right==0)return -1;
        if(right==0)return 0;
        if(left==0)return 1;
        if(friends!=foes)return friends<foes?0:1;
        return preferred;
    }
    void death(Mob mob){
        if(summons.remove(mob.getUniqueId())!=null)return;
        if(live.remove(mob.getUniqueId())==null)return;
        int team=sides.get(mob.getUniqueId());
        active[team]--;
        Player killer=mob.getKiller();
        if(validTarget(killer)&&enemies(team,sideOf(killer)))room.kills.merge(killer.getUniqueId(),1,Integer::sum);
        if(remaining(team)==0&&battleResult()!=-2)plugin.games.scheduleSettle(room);
    }
    void close(){
        var copy=new ArrayList<>(live.values());
        copy.addAll(summons.values());summons.clear();
        var effectCopy=List.copyOf(effects.keySet());
        live.clear();sides.clear();effects.clear();
        for(long key:tickets)bases[0].getWorld().removePluginChunkTicket((int)(key>>32),(int)key,plugin);
        tickets.clear();
        pending.forEach(ArrayDeque::clear);
        Arrays.fill(active,0);
        for(Mob mob:copy)mob.remove();
        for(UUID id:effectCopy){
            Entity effect=Bukkit.getEntity(id);
            if(effect!=null&&effect.isValid())effect.remove();
        }
    }
    void tick(){
        if(room.preparing()||room.settling)return;
        if(battleResult()!=-2){plugin.games.scheduleSettle(room);return;}
        tick++;
        var players=new ArrayList<Player>();
        for(UUID id:room.alive){
            Player p=Bukkit.getPlayer(id);
            if(validTarget(p))players.add(p);
        }
        if(tick%100==0)effects.keySet().removeIf(id->Bukkit.getEntity(id)==null);
        if(tick%10==0){
            summons.values().removeIf(mob->mob.isDead()||!mob.isValid()||mob.getWorld()!=room.world);
            for(var it=live.values().iterator();it.hasNext();){
                Mob mob=it.next();
                if(!mob.isDead()&&mob.isValid()&&mob.getWorld()==room.world)continue;
                it.remove();
                int team=sides.remove(mob.getUniqueId());
                active[team]--;
                // A creeper's explosion discards it without a conventional death event.
                // Never replenish a dead fighter or it could explode indefinitely.
                if(!mob.isDead())pending.get(team).addLast(mob.getType());
                if(mob.isValid())mob.remove();
            }
        }
        long start=System.nanoTime();
        for(int i=0;i<SPAWN_BATCH;i++){
            int team=nextSide(preferred,pending.get(0).size(),pending.get(1).size(),active[0],active[1],MAX_ACTIVE);
            if(team<0)break;
            Location location=spawn(team);
            if(location==null){
                if(++failed[team]>200&&(live.isEmpty()||active[team]==0))throw new IllegalStateException("场地内没有适合怪物的落脚点。");
                break;
            }
            var queue=pending.get(team);
            Mob mob=(Mob)room.world.spawnEntity(location,queue.getFirst(),CreatureSpawnEvent.SpawnReason.CUSTOM);
            if(mob.isDead()||!mob.isInWorld()){
                if(++failed[team]>30)throw new IllegalStateException("当前地图禁止生成怪物。");
                break;
            }
            failed[team]=0;
            queue.removeFirst();
            live.put(mob.getUniqueId(),mob);
            sides.put(mob.getUniqueId(),team);
            active[team]++;
            preferred=1-team;
            mob.setCanPickupItems(false);
            mob.setPersistent(false);
            mob.setRemoveWhenFarAway(false);
            mob.setAware(true);
            if(mob instanceof PiglinAbstract piglin)piglin.setImmuneToZombification(true);
            if(mob instanceof Hoglin hoglin)hoglin.setImmuneToZombification(true);
            if(mob instanceof Slime slime&&slime.getSize()<2)slime.setSize(2);
            var range=mob.getAttribute(Attribute.FOLLOW_RANGE);
            if(range!=null)range.setBaseValue(Math.max(64,range.getBaseValue()));
            FlashMonsterGear.equip(plugin,room,mob,room.monsters.side(team==0));
            if(room.monsters.side(true).total()>0){
                mob.customName(Text.teamName(FlashMonsterPlan.label(mob.getType()),team));
                mob.setCustomNameVisible(false);
            }
            assign(mob,players);
            if(System.nanoTime()-start>=4_000_000L)break;
        }
        // Stagger retargeting so thousands of mobs never rescan the entire roster together.
        for(var row:List.of(live,summons))for(var mob:row.values())if(Math.floorMod(mob.getEntityId()+tick,12)==0&&mob.isValid()
                &&(!validTarget(mob,mob.getTarget())||Math.floorMod(mob.getEntityId()+tick,60)==0))assign(mob,players);
    }
    private void assign(Mob mob,List<Player> players){
        Location from=mob.getLocation();
        LivingEntity best=null;
        double distance=Double.MAX_VALUE;
        int team=sideOf(mob);
        if(team<0)return;
        for(var player:players){
            if(!enemies(team,sideOf(player)))continue;
            double d=from.distanceSquared(player.getLocation());
            if(d<distance){distance=d;best=player;}
        }
        if(active[1-team]>0||!summons.isEmpty()){
            for(var row:List.of(live,summons))for(Mob other:row.values()){
                if(!validTarget(mob,other))continue;
                double d=from.distanceSquared(other.getLocation());
                if(d<distance){distance=d;best=other;}
                if(distance<1.5)break;
            }
        }
        if(best!=mob.getTarget()){
            if(best!=null){
                if(mob instanceof Bee bee&&!bee.hasStung())bee.setAnger(600);
                if(mob instanceof Wolf wolf)wolf.setAngry(true);
                if(mob instanceof Warden warden&&warden.getAnger(best)<80)warden.setAnger(best,100);
            }
            mob.setTarget(best);
        }
        // Extend pursuit across large arenas in short steps, without asking the
        // pathfinder for a full cross-world path on every entity.
        if(best!=null&&distance>32*32&&mob instanceof Creature&&!mob.getPathfinder().hasPath()){
            var delta=best.getLocation().toVector().subtract(from.toVector()).normalize().multiply(16);
            var toward=from.clone().add(delta);
            if(toward.isChunkLoaded()&&plugin.duels.inside(room,toward))mob.getPathfinder().moveTo(toward,1.0);
        }
    }
    record Offset(int x,int z){}
    static List<Offset> spawnCells(){
        var cells=new ArrayList<Offset>();
        for(int x=-6;x<=6;x++)for(int z=-6;z<=6;z++)
            if(x*x+z*z<=36)cells.add(new Offset(x,z));
        cells.sort(Comparator.comparingInt(o->o.x()*o.x()+o.z()*o.z()));
        return List.copyOf(cells);
    }
    static boolean ownSide(double x,double z,Location home,Location away){
        double dx=x-home.getX(),dz=z-home.getZ(),ax=x-away.getX(),az=z-away.getZ();
        return dx*dx+dz*dz<ax*ax+az*az;
    }
    private Location spawn(int team){
        World w=room.world;
        Location home=bases[team];
        // The first choice is the published team spawn. Occupied cells only
        // move the search outwards within that team's own six-block area.
        for(int attempt=0;attempt<16;attempt++){
            int index=sequence[team];
            sequence[team]=(index+1)%CELLS.size();
            Offset offset=CELLS.get(index);
            double px=home.getX()+offset.x(),pz=home.getZ()+offset.z();
            if(!ownSide(px,pz,home,bases[1-team])||!plugin.duels.bounds(room).horizontal(px,pz))continue;
            int x=Location.locToBlock(px),z=Location.locToBlock(pz);
            int cx=x>>4,cz=z>>4;
            long key=((long)cx<<32)|(cz&0xffffffffL);
            if(!tickets.contains(key)&&w.addPluginChunkTicket(cx,cz,plugin))tickets.add(key);
            if(!w.isChunkLoaded(cx,cz))continue;
            for(int dy:HEIGHTS){
                int feet=home.getBlockY()+dy;
                if(feet<=w.getMinHeight()||feet+2>=w.getMaxHeight())continue;
                Location point=new Location(w,px,feet,pz,home.getYaw(),0);
                var ground=w.getBlockAt(x,feet-1,z);
                if(!plugin.duels.inside(room,point)||!ground.getType().isSolid()
                        ||ground.getType()==Material.BARRIER||ground.getType()==Material.MAGMA_BLOCK
                        ||ground.getType()==Material.CACTUS)continue;
                if(!safeSpace(w,x,feet,z)||!safeSpace(w,x,feet+1,z)||!safeSpace(w,x,feet+2,z))continue;
                if(!w.getNearbyLivingEntities(point,.65,1,.65).isEmpty())break;
                sequence[team]=0;
                return point;
            }
        }
        return null;
    }
    private static boolean safeSpace(World world,int x,int y,int z){
        var block=world.getBlockAt(x,y,z);
        return block.isPassable()&&!block.isLiquid()&&switch(block.getType()){
            case FIRE,SOUL_FIRE,POWDER_SNOW,SWEET_BERRY_BUSH -> false;
            default -> true;
        };
    }
}

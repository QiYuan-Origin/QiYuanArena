package cn.qiyuan.arena;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.destroystokyo.paper.event.player.PlayerUseUnknownEntityEvent;
import io.papermc.paper.event.packet.ClientTickEndEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/** Corrects two stale-target inputs without changing crystal damage, item consumption or vanilla reach. */
final class PvpCrystals implements Listener {
    private final ArenaPlugin plugin;
    private final Map<Integer,Crystal> live=new HashMap<>();
    private final Map<Integer,Crystal> removed=new HashMap<>();
    private final Map<UUID,Input> inputs=new HashMap<>();
    private final Map<UUID,Map<Block,Sync>> blockSyncs=new HashMap<>();
    private long tick;

    private record Scope(Room room,int generation,World world) {
        Scope(Room room){this(room,room.generation,room.world);}
        boolean matches(Room r){return r==room&&r.generation==generation&&r.world==world;}
    }
    private record Crystal(Scope scope,UUID uuid,int x,int y,int z,long age) {
        Block support(){return scope.world.getBlockAt(x,y,z);}
    }
    private record Sync(Scope scope,Block block,BlockData previous,boolean always){}
    private static final class Input {
        final Scope scope;
        boolean consumed,blocked,mining,attackAllowed;
        EnderCrystal target;
        Crystal staleAttack;
        long updated;
        Input(Room r,long now){scope=new Scope(r);updated=now;}
    }

    PvpCrystals(ArenaPlugin plugin){this.plugin=plugin;}
    private Room active(Player p){Room r=plugin.pvp.active(p);return r!=null&&r.placingAllowed()&&r.pvp.crystals()?r:null;}
    private boolean valid(Scope scope){
        Room r=scope.room;
        return PvpEngine.scope(r)&&r.placingAllowed()&&r.pvp.crystals()&&scope.matches(r)&&plugin.games.rooms.get(r.id)==r;
    }
    private boolean editable(Room r,Block b){return r.editable(plugin.duels.bounds(r),b);}
    private Room room(World w){
        for(Room r:plugin.games.rooms.values())if(r.world==w&&PvpEngine.scope(r)&&r.placingAllowed()&&r.pvp.crystals())return r;
        return null;
    }
    private Input input(Player p,Room r){
        Input i=inputs.get(p.getUniqueId());
        if(i==null||!i.scope.matches(r)){i=new Input(r,tick);inputs.put(p.getUniqueId(),i);}
        i.updated=tick;return i;
    }
    private void block(Player p){Room r=active(p);if(r!=null)input(p,r).blocked=true;}
    private static ServerPlayer handle(Player p){return ((CraftPlayer)p).getHandle();}
    private static boolean synchronised(Material material){return material==Material.OBSIDIAN||material==Material.RESPAWN_ANCHOR;}
    private static RayTraceResult ray(Player p,double range){
        Location eye=p.getEyeLocation();
        if(!(range>0)||!Double.isFinite(range))return null;
        return p.getWorld().rayTrace(eye,eye.getDirection(),range,FluidCollisionMode.NEVER,false,0,
                e->{
                    if(e==p||!e.isValid()||!p.canSee(e))return false;
                    var nms=((CraftEntity)e).getHandle();
                    return !nms.isSpectator()&&nms.isPickable()&&!nms.isPassengerOfSameVehicle(handle(p));
                });
    }
    private EnderCrystal target(Player p,Room r){
        ServerPlayer h=handle(p);
        RayTraceResult ray=ray(p,h.entityInteractionRange());
        if(ray==null||!(ray.getHitEntity() instanceof EnderCrystal crystal)||!editable(r,crystal.getLocation().getBlock()))return null;
        if(!h.isWithinEntityInteractionRange(((CraftEntity)crystal).getHandle(),0))return null;
        Crystal tracked=live.get(crystal.getEntityId());
        return tracked!=null&&tracked.scope.matches(r)&&tracked.uuid.equals(crystal.getUniqueId())&&tracked.age<tick?crystal:null;
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void add(EntityAddToWorldEvent e){
        if(!(e.getEntity() instanceof EnderCrystal crystal))return;
        Room r=room(e.getWorld());if(r==null||!editable(r,crystal.getLocation().getBlock()))return;
        Block b=crystal.getLocation().getBlock().getRelative(BlockFace.DOWN);
        int id=crystal.getEntityId();
        removed.remove(id);
        live.put(id,new Crystal(new Scope(r),crystal.getUniqueId(),b.getX(),b.getY(),b.getZ(),tick));
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void removed(EntityRemoveEvent e){
        if(!(e.getEntity() instanceof EnderCrystal crystal))return;
        if(e.getCause()!=EntityRemoveEvent.Cause.DEATH&&e.getCause()!=EntityRemoveEvent.Cause.EXPLODE
                &&e.getCause()!=EntityRemoveEvent.Cause.HIT)return;
        Crystal old=live.remove(crystal.getEntityId());
        if(old==null||!valid(old.scope)||!old.uuid.equals(crystal.getUniqueId()))return;
        removed.put(crystal.getEntityId(),new Crystal(old.scope,old.uuid,old.x,old.y,old.z,tick));
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void removeFromWorld(EntityRemoveFromWorldEvent e){
        if(e.getEntity() instanceof EnderCrystal crystal)live.remove(crystal.getEntityId());
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void place(EntityPlaceEvent e){if(e.getPlayer()!=null&&e.getEntity() instanceof EnderCrystal)block(e.getPlayer());}

    /** Right-clicking an already destroyed crystal can still express a valid click on its base. */
    @EventHandler(priority=EventPriority.MONITOR)
    public void unknown(PlayerUseUnknownEntityEvent e){
        Player p=e.getPlayer();Room r=active(p);if(r==null)return;
        Input i=input(p,r);
        if(e.isAttack()){
            Crystal stale=removed.get(e.getEntityId());
            if(stale==null||!stale.scope.matches(r)||!PvpCrystalRules.recent(tick,stale.age))return;
            if(!i.consumed&&!i.mining&&i.target==null){
                ServerPlayer h=handle(p);
                i.attackAllowed=!h.isUsingItem()&&!h.cannotAttackWithItem(h.getMainHandItem(),5);
                i.staleAttack=stale;
                i.target=target(p,r);
            }
            return;
        }
        i.blocked=true;
        if(i.consumed||e.getClickedRelativePosition()==null||e.getHand()==null)return;
        Crystal c=removed.get(e.getEntityId());
        if(c==null||!c.scope.matches(r)||!PvpCrystalRules.recent(tick,c.age))return;
        ServerPlayer h=handle(p);
        InteractionHand hand=e.getHand()==EquipmentSlot.HAND?InteractionHand.MAIN_HAND:InteractionHand.OFF_HAND;
        var item=h.getItemInHand(hand);
        if(!item.is(net.minecraft.world.item.Items.END_CRYSTAL)||h.getCooldowns().isOnCooldown(item)||h.isUsingItem())return;
        RayTraceResult hit=ray(p,h.blockInteractionRange());
        Block base=c.support();
        if(hit==null||hit.getHitBlock()==null||!base.equals(hit.getHitBlock())||hit.getHitBlockFace()==null
                ||!PvpCrystalRules.support(base.getType())||!editable(r,base.getRelative(BlockFace.UP)))return;
        BlockPos pos=new BlockPos(c.x,c.y,c.z);
        if(!h.isWithinBlockInteractionRange(pos,0)||!h.mayInteract(h.level(),pos))return;
        Vector v=hit.getHitPosition();
        BlockHitResult realHit=new BlockHitResult(new Vec3(v.getX(),v.getY(),v.getZ()),CraftBlock.blockFaceToNotch(hit.getHitBlockFace()),pos,false);
        // The underlying vanilla call runs PlayerInteractEvent / EntityPlaceEvent and validates collisions,
        // support, item cooldown and inventory. Never directly spawn an entity or subtract a stack.
        i.consumed=true;
        h.gameMode.useItemOn(h,h.level(),item,hand,realHit);
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void normalAttack(PrePlayerAttackEntityEvent e){
        Room r=active(e.getPlayer());if(r!=null)input(e.getPlayer(),r).blocked=true;
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void end(ClientTickEndEvent e){
        Player p=e.getPlayer();Room r=active(p);
        Input i=inputs.get(p.getUniqueId());
        if(r==null||i==null||!i.scope.matches(r)){inputs.remove(p.getUniqueId());return;}
        EnderCrystal candidate=i.target;
        boolean attempt=!i.blocked&&!i.consumed&&!i.mining&&i.attackAllowed&&candidate!=null&&candidate.isValid()
                &&candidate==target(p,r)&&sameSupport(i.staleAttack,live.get(candidate.getEntityId()))
                &&PvpCrystalRules.matureReplacement(tick,live.get(candidate.getEntityId()).age);
        i.target=null;i.blocked=false;i.consumed=false;i.attackAllowed=false;i.updated=tick;
        i.staleAttack=null;
        if(!attempt)return;
        ServerPlayer h=handle(p);
        var weapon=h.getMainHandItem();
        if(h.isUsingItem()||weapon.has(DataComponents.PIERCING_WEAPON))return;
        // PrePlayerAttackEntityEvent and the normal damage/explosion protection still run.
        h.attack(((CraftEntity)candidate).getHandle());
        i.blocked=false;
    }
    private static boolean sameSupport(Crystal old,Crystal current){
        return old!=null&&current!=null&&old.scope.matches(current.scope.room)
                &&old.x==current.x&&old.y==current.y&&old.z==current.z;
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void right(PlayerInteractEvent e){
        if(e.getAction().isRightClick()){
            block(e.getPlayer());
            Room r=active(e.getPlayer());Block b=e.getClickedBlock();
            if(r!=null&&b!=null&&b.getType()==Material.RESPAWN_ANCHOR&&editable(r,b)
                    &&e.useInteractedBlock()!=Event.Result.DENY)queueSync(e.getPlayer(),r,b,false);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void rightEntity(PlayerInteractEntityEvent e){block(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void rightPreciseEntity(PlayerInteractAtEntityEvent e){block(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void drop(PlayerDropItemEvent e){block(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void swap(PlayerSwapHandItemsEvent e){block(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void slot(PlayerItemHeldEvent e){block(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void damage(BlockDamageEvent e){Room r=active(e.getPlayer());if(r!=null){Input i=input(e.getPlayer(),r);i.blocked=true;i.mining=!e.isCancelled()&&!e.getInstaBreak();}}
    @EventHandler(priority=EventPriority.MONITOR)
    public void abort(BlockDamageAbortEvent e){stopMining(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void broke(BlockBreakEvent e){stopMining(e.getPlayer());}
    private void stopMining(Player p){Room r=active(p);if(r!=null){Input i=input(p,r);i.blocked=true;i.mining=false;}}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placedBlock(BlockPlaceEvent e){
        Player p=e.getPlayer();Room r=active(p);Block b=e.getBlockPlaced();
        if(r==null||!e.canBuild()||!synchronised(b.getType())||!editable(r,b)||plugin.pvp.preserveSwapBlock(p))return;
        queueSync(p,r,b,true);
    }
    private void queueSync(Player p,Room r,Block b,boolean always){
        blockSyncs.computeIfAbsent(p.getUniqueId(),ignored->new HashMap<>())
                .put(b,new Sync(new Scope(r),b,b.getBlockData(),always));
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e){UUID uuid=e.getPlayer().getUniqueId();inputs.remove(uuid);blockSyncs.remove(uuid);}

    void tick(){
        tick++;
        removed.values().removeIf(c->!valid(c.scope)||!PvpCrystalRules.recent(tick,c.age));
        live.values().removeIf(c->!valid(c.scope));
        inputs.entrySet().removeIf(e->{
            Player p=plugin.getServer().getPlayer(e.getKey());Input i=e.getValue();
            return p==null||!i.scope.matches(active(p))||tick-i.updated>PvpCrystalRules.STALE_TICKS;
        });
        for(var entry:blockSyncs.entrySet()){
            Player p=plugin.getServer().getPlayer(entry.getKey());
            if(p==null||plugin.pvp.preserveSwapBlock(p))continue;
            for(Sync sync:entry.getValue().values()){
                if(sync.scope.matches(active(p))&&sync.block.getChunk().isLoaded()&&editable(sync.scope.room,sync.block)){
                    BlockData actual=sync.block.getBlockData();
                    if(sync.always||!actual.equals(sync.previous))p.sendBlockChange(sync.block.getLocation(),actual);
                }
            }
        }
        blockSyncs.clear();
    }
    void close(){live.clear();removed.clear();inputs.clear();blockSyncs.clear();}
}

package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LargeFireball;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BlockVector;
import org.bukkit.util.Vector;

/** Native flight and fuse, one room-scoped blast instead of a vanilla explosion. */
final class BedWarsItems implements Listener {
    private final ArenaPlugin plugin;
    private final Map<UUID,Shot> shots=new HashMap<>();
    private final Map<UUID,Integer> lastUse=new HashMap<>();
    private BukkitTask timer;
    private record Shot(Room room,int generation,Player owner,Entity entity,int tick,UUID directHit) {
        Shot contact(UUID target){return new Shot(room,generation,owner,entity,tick,target);}
    }

    BedWarsItems(ArenaPlugin plugin){this.plugin=plugin;}

    @EventHandler(priority=EventPriority.HIGH)
    public void use(PlayerInteractEvent event){
        Material item=event.getMaterial();
        if(!event.getAction().isRightClick()||event.getHand()==null
                ||item!=Material.FIRE_CHARGE&&item!=Material.TNT)return;
        Player player=event.getPlayer();
        Room room=plugin.games.room(player);
        if(!BedWars.active(room))return;
        // Right-clicking air already denies the block action. Only the item result matters.
        boolean denied=event.useItemInHand()==Event.Result.DENY;
        event.setCancelled(true);
        if(denied||!BedWars.items(room)||room.settling||!active(room,player))return;
        EquipmentSlot hand=event.getHand();
        ItemStack stack=player.getInventory().getItem(hand);
        if(stack.isEmpty()||!stack.equals(event.getItem()))return;
        int now=Bukkit.getCurrentTick();
        tryUse(player.getUniqueId(),now,()->launch(event,room,player,hand,stack.clone(),now));
    }

    // Spawning an entity dispatches synchronous plugin callbacks. Reserve both hands
    // before those callbacks and roll back the reservation if no item was consumed.
    boolean tryUse(UUID owner,int now,BooleanSupplier launch){
        if(!ready(lastUse.get(owner),now))return false;
        lastUse.put(owner,now);
        boolean committed=false;
        try{
            committed=launch.getAsBoolean();
            return committed;
        }finally{
            if(!committed)lastUse.remove(owner,now);
        }
    }

    private boolean launch(PlayerInteractEvent event,Room room,Player player,EquipmentSlot hand,ItemStack stack,int now){
        int generation=room.generation,slot=player.getInventory().getHeldItemSlot();
        Material item=stack.getType();
        Entity entity;
        if(item==Material.TNT){
            Block clicked=event.getClickedBlock();
            if(clicked==null||clicked.getWorld()!=room.world||!room.placingAllowed())return false;
            Block target=clicked.getRelative(event.getBlockFace());
            if(!target.isEmpty()||!allowedTnt(target.getX(),target.getY(),target.getZ()))return false;
            entity=room.world.spawn(target.getLocation().add(.5,0,.5),TNTPrimed.class,tnt->{
                tnt.setPersistent(false);
                tnt.setSource(player);
                tnt.setVelocity(new Vector());
                tnt.setFuseTicks(60);
                tnt.setYield(0);
                tnt.setIsIncendiary(false);
            });
        }else{
            Location eye=player.getEyeLocation();
            Vector direction=eye.getDirection();
            entity=room.world.spawn(eye,LargeFireball.class,ball->{
                ball.setPersistent(false);
                ball.setShooter(player);
                ball.setYield(0);
                ball.setIsIncendiary(false);
                ball.setAcceleration(direction.clone().multiply(.07));
                ball.setVelocity(direction.clone().multiply(1.4));
            });
        }
        // Never charge a replacement stack or let a callback move a shot into a new round.
        Shot shot=new Shot(room,generation,player,entity,now,null);
        if(!live(shot)||hand==EquipmentSlot.HAND&&player.getInventory().getHeldItemSlot()!=slot
                ||!stack.equals(player.getInventory().getItem(hand))){
            entity.remove();
            return false;
        }
        shots.put(entity.getUniqueId(),shot);
        if(timer==null)timer=Bukkit.getScheduler().runTaskTimer(plugin,this::tick,1L,1L);
        player.getInventory().setItem(hand,stack.getAmount()==1?null:stack.asQuantity(stack.getAmount()-1));
        room.protection.remove(player.getUniqueId());
        plugin.audio.bedAt(room,entity.getLocation(),item==Material.TNT?"tnt":"fireball");
        return true;
    }

    static boolean ready(Integer previous,int now){return previous==null||now-previous>=5;}
    static boolean allowedTnt(int x,int y,int z){
        return BedWars.inside(x,y,z)&&BedWars.bedTeam(x,y,z)<0&&!BedWarsEvents.spawnProtected(x,y,z);
    }
    static boolean current(Room room,int generation,UUID owner){
        return BedWars.items(room)&&room.generation==generation&&!room.settling&&PvpEngine.enrolled(room,owner);
    }
    private boolean active(Room room,Player player){
        return plugin.pvp.active(player)==room;
    }
    private boolean live(Shot shot){
        Entity entity=shot.entity();
        if(!entity.isValid()||entity.getWorld()!=shot.room().world
                ||!current(shot.room(),shot.generation(),shot.owner().getUniqueId())
                ||!active(shot.room(),shot.owner()))return false;
        return entity instanceof LargeFireball ball?ball.getShooter()==shot.owner()
                :entity instanceof TNTPrimed tnt&&tnt.getSource()==shot.owner();
    }
    private void tick(){
        int now=Bukkit.getCurrentTick();
        lastUse.values().removeIf(previous->ready(previous,now));
        shots.values().removeIf(shot->{
            if(now-shot.tick()<120&&live(shot))return false;
            shot.entity().remove();
            return true;
        });
        if(shots.isEmpty()&&lastUse.isEmpty()){timer.cancel();timer=null;}
    }
    @EventHandler public void disable(PluginDisableEvent event){
        if(event.getPlugin()!=plugin)return;
        if(timer!=null){timer.cancel();timer=null;}
        for(Shot shot:shots.values())shot.entity().remove();
        shots.clear();lastUse.clear();
    }

    // A cancelled entity hit can keep flying. Only the actual contact which leads
    // to prime may use flight direction. A ground/wall hit always clears the target.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void contact(ProjectileHitEvent event){
        if(event.getEntity() instanceof LargeFireball ball)
            shots.computeIfPresent(ball.getUniqueId(),(id,shot)->
                    shot.contact(event.getHitEntity() instanceof Player player?player.getUniqueId():null));
    }

    // LargeFireball applies a direct hit before ExplosionPrimeEvent. Suppress that extra
    // hit and deflection. The custom damage below runs only after removing the shot.
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void direct(EntityDamageByEntityEvent event){
        if(event.getDamager() instanceof LargeFireball fire&&shots.containsKey(fire.getUniqueId())
                ||event.getEntity() instanceof LargeFireball ball&&shots.containsKey(ball.getUniqueId()))
            event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void prime(ExplosionPrimeEvent event){
        Shot shot=shots.remove(event.getEntity().getUniqueId());
        if(shot==null||event.isCancelled())return;
        event.setCancelled(true);
        if(!live(shot))return;
        boolean tnt=shot.entity() instanceof TNTPrimed;
        Location center=shot.entity().getLocation();
        // Paper moves the projectile to the exact hit point. Start traces just outside
        // the impacted face so walls stop blasts instead of hiding the exposed face.
        if(tnt)center.add(0,.49,0);
        else{
            var velocity=shot.entity().getVelocity();
            if(velocity.lengthSquared()>1e-8)center.subtract(velocity.normalize().multiply(.025));
        }
        if(!allowedBlast(tnt,center.getBlockX(),center.getBlockY(),center.getBlockZ()))return;
        Room room=shot.room();
        room.world.spawnParticle(Particle.EXPLOSION_EMITTER,center,1);
        plugin.audio.bedAt(room,center,"explosion");
        // Resolve both sides of the fireball against the original cover. Keep the
        // TNT jump's existing post-demolition trace and damage the shooter last.
        Impact jump=tnt?null:impact(shot,center,shot.owner(),false);
        for(UUID id:List.copyOf(room.alive)){
            if(id.equals(shot.owner().getUniqueId()))continue;
            Player enemy=Bukkit.getPlayer(id);
            if(enemy!=null&&active(room,enemy)&&!plugin.games.protectedNow(room,id)
                    &&!room.members.get(id).equals(room.members.get(shot.owner().getUniqueId())))
                apply(shot,center,enemy,impact(shot,center,enemy,tnt));
        }
        if(!live(shot))return;
        if(room.miningAllowed())breakCover(room,center,tnt);
        apply(shot,center,shot.owner(),tnt?impact(shot,center,shot.owner(),true):jump);
    }

    static boolean allowedBlast(boolean tnt,int x,int y,int z){
        // The top face of a legal Y=95 bridge is already above build height.
        // Airborne player hits share the arena footprint, never its edit permission.
        return tnt?BedWars.inside(x,y,z):BedWars.insideColumn(x,z);
    }

    record Impact(double damage,Vector velocity) {}

    static Impact tntImpact(boolean self,Vector delta,Vector motion){
        double distance=delta.length();
        if(distance>=5)return null;
        double strength=1-distance/5;
        double scale=strength*1.65/Math.max(.6,Math.hypot(delta.getX(),delta.getZ()));
        double lift=strength*1.1*Math.clamp(.75+delta.getY()*.35,.2,1.2);
        var push=new Vector(delta.getX()*scale,lift,delta.getZ()*scale);
        return new Impact(strength*(self?3:9),motion.clone().multiply(.5).add(push));
    }

    record FireballKb(double selfHorizontal,double selfVertical,double enemyHorizontal,double enemyVertical){
        static FireballKb read(ConfigurationSection config){
            return new FireballKb(value(config,"self.horizontal"),value(config,"self.vertical"),
                    value(config,"enemy.horizontal"),value(config,"enemy.vertical"));
        }
        private static double value(ConfigurationSection config,String axis){
            String path="duels.bedwars-fireball-kb."+axis;
            if(!(config.get(path) instanceof Number number)||!Double.isFinite(number.doubleValue())
                    ||number.doubleValue()<0||number.doubleValue()>2)
                throw new IllegalArgumentException(path+" 必须为 0～2 之间的数值。");
            return number.doubleValue();
        }

        Impact impact(boolean self,Vector delta,Vector motion,Vector directFlight){
            double distance=delta.length();
            if(distance>=4)return null;
            // Keep the original damage curve. A close hit on a crouching player,
            // the edge of their hit box or a jumping shooter should still push.
            double damage=(1-distance/4)*(self?2:6);
            double power=Math.min(1,(4-distance)/3);
            double x=delta.getX(),z=delta.getZ();
            double divisor=Math.max(.6,Math.hypot(x,z));
            if(!self&&directFlight!=null&&directFlight.lengthSquared()>1e-8){
                x=directFlight.getX();
                z=directFlight.getZ();
                // Do not normalize a near-vertical shot's rounding noise to full KB.
                divisor=Math.max(directFlight.length()*.35,Math.hypot(x,z));
            }
            double horizontal=self?selfHorizontal:enemyHorizontal;
            double vertical=self?selfVertical:enemyVertical;
            double pushX=horizontal*power*x/divisor,pushZ=horizontal*power*z/divisor;
            double lift=vertical*power*(self?Math.clamp(.68+delta.getY()*.4,0,1):1);

            // Near the impact, limit carried momentum so a sprint or a fall cannot
            // swallow a strong launch. Fade back to unmodified motion at the rim.
            // A centered jump has no horizontal impulse and keeps its run-up.
            double speed=Math.hypot(motion.getX(),motion.getZ());
            double carry=(self?.65:.35)/Math.max(1,speed/.5);
            double blend=Math.min(1,Math.hypot(pushX,pushZ)/.65);
            double keep=1-blend*(1-carry);
            double rise=Math.clamp(motion.getY(),0,.4)*(self?.22:.12);
            double y=motion.getY()+Math.min(1,lift/.35)*(rise-motion.getY())+lift;
            return new Impact(damage,new Vector(motion.getX()*keep+pushX,y,motion.getZ()*keep+pushZ));
        }
    }

    private Vector fireballMotion(Player player){
        // Clients report movement separately from server impulses. Never add both:
        // a pending velocity packet already represents the next movement.
        var handle=((CraftPlayer)player).getHandle();
        if(handle.hurtMarked)return player.getVelocity();
        var motion=handle.getKnownMovement();
        return new Vector(motion.x,motion.y,motion.z);
    }

    private Impact impact(Shot shot,Location center,Player target,boolean tnt){
        Vector delta=target.getLocation().add(0,.8,0).toVector().subtract(center.toVector());
        boolean self=target==shot.owner();
        if(delta.lengthSquared()>=(tnt?25:16)||!visible(center,delta,null))return null;
        if(tnt)return tntImpact(self,delta,target.getVelocity());
        Vector flight=target.getUniqueId().equals(shot.directHit())?shot.entity().getVelocity():null;
        return plugin.files.fireballKb.impact(self,delta,fireballMotion(target),flight);
    }

    private void apply(Shot shot,Location center,Player target,Impact hit){
        if(hit==null||!live(shot)||!active(shot.room(),target))return;
        target.damage(hit.damage(),DamageSource.builder(DamageType.PLAYER_EXPLOSION)
                .withCausingEntity(shot.owner()).withDirectEntity(shot.entity()).withDamageLocation(center).build());
        if(current(shot.room(),shot.generation(),target.getUniqueId())&&active(shot.room(),target))
            target.setVelocity(hit.velocity());
    }

    static boolean breakable(boolean tnt,Material type){
        return type.name().endsWith("_WOOL")||tnt&&type.name().endsWith("_PLANKS");
    }
    private static boolean visible(Location center,Vector delta,Block target){
        if(delta.lengthSquared()<1e-8)return true;
        var result=center.getWorld().rayTraceBlocks(center,delta,delta.length(),FluidCollisionMode.NEVER,true);
        return result==null||target!=null&&target.equals(result.getHitBlock());
    }
    private static void breakCover(Room room,Location center,boolean tnt){
        double radius=tnt?3.25:2.25;
        int limit=(int)Math.ceil(radius);
        List<Block> exposed=new ArrayList<>();
        Block origin=center.getBlock();
        for(int x=-limit;x<=limit;x++)for(int y=-limit;y<=limit;y++)for(int z=-limit;z<=limit;z++){
            Block block=origin.getRelative(x,y,z);
            if(!breakable(tnt,block.getType())||!BedWars.canEdit(room,block))continue;
            var delta=block.getLocation().add(.5,.5,.5).toVector().subtract(center.toVector());
            if(delta.lengthSquared()<=radius*radius&&visible(center,delta,block))exposed.add(block);
        }
        // Never let removal of the front layer open a second ray in the same blast.
        for(Block block:exposed){
            block.setType(Material.AIR,false);
            room.bedBlocks.remove(new BlockVector(block.getX(),block.getY(),block.getZ()));
        }
    }
}

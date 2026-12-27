package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BlocksAttacks;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.Weapon;
import io.papermc.paper.datacomponent.item.blocksattacks.DamageReduction;
import io.papermc.paper.datacomponent.item.blocksattacks.ItemDamageFunction;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.player.PlayerItemGroupCooldownEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.util.CraftVector;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** Only issued equipment and current fighters in a legacy match are changed. */
final class LegacyCombat implements Listener {
    private final ArenaPlugin plugin;
    private final NamespacedKey speed,attackFloor;
    private final Map<UUID,Player> pendingAttacks=new HashMap<>();
    private final Map<UUID,State> states=new HashMap<>();
    private record State(Player player,Room room,int generation,int saturated,int unsaturated,Set<UUID> exemptions) {}
    private final Map<UUID,Integer> lastUtilityHit=new HashMap<>();

    LegacyCombat(ArenaPlugin plugin){
        this.plugin=plugin;
        speed=new NamespacedKey(plugin,"legacy_attack_speed");
        attackFloor=new NamespacedKey(plugin,"legacy_attack_floor");
    }

    // A component gives both clients native press/hold/release feedback. Zero native reduction
    // avoids the modern full-shield path, reflected arrows, axe disables and shield knockback.
    // The legacy half-damage rule runs once in the accepted damage event below.
    static void prepare(Room room,ItemStack[] items){
        if(!LegacyKits.active(room))return;
        LegacyHands.prepare(items);
        for(var item:items)if(item!=null&&!item.isEmpty())prepareItem(room,item);
    }
    static void prepareItem(Room room,ItemStack item){
        if(!LegacyKits.active(room))return;
        if(item.getType()==Material.SHIELD){
            item.unsetData(DataComponentTypes.BLOCKS_ATTACKS);
            item.unsetData(DataComponentTypes.EQUIPPABLE);
            return;
        }
        prepareWeapon(item);
        if(!sword(item.getType()))return;
        if(!room.pvp.legacy().block()){
            item.unsetData(DataComponentTypes.BLOCKS_ATTACKS);
            return;
        }
        item.setData(DataComponentTypes.BLOCKS_ATTACKS,BlocksAttacks.blocksAttacks()
                .blockDelaySeconds(0).disableCooldownScale(0)
                .damageReductions(List.of(DamageReduction.damageReduction()
                        .horizontalBlockingAngle(180).base(0).factor(0).build()))
                .itemDamage(ItemDamageFunction.itemDamageFunction().threshold(0).base(0).factor(0).build()).build());
    }
    private static boolean sword(Material material){return material.name().endsWith("_SWORD");}
    Room active(Player player){
        Room room=plugin.pvp.active(player);
        return LegacyKits.active(room)?room:null;
    }
    static boolean loadoutMember(Room room,UUID id){
        return LegacyKits.active(room)&&room.state==Room.State.PLAYING&&room.members.containsKey(id)&&room.alive.contains(id)
                &&!room.exited.contains(id)&&!room.spectators.contains(id);
    }
    private void apply(Player player,Room room){
        UUID id=player.getUniqueId();
        State previous=states.get(id);
        if(previous!=null){
            if(previous.player()==player&&previous.room()==room&&previous.generation()==room.generation)return;
            restore(previous.player());
        }
        State current=new State(player,room,room.generation,player.getSaturatedRegenRate(),player.getUnsaturatedRegenRate(),new java.util.HashSet<>());
        states.put(id,current);
        // Paper also uses the global collidable flag for isPickable(). Do not
        // disable it: opt out only of physical pushing between these two bodies.
        for(UUID peer:room.alive){
            State other=states.get(peer);
            if(other==null||other==current||other.room()!=room||other.generation()!=room.generation)continue;
            exempt(current,peer);
            exempt(other,id);
        }
        var attribute=Objects.requireNonNull(player.getAttribute(Attribute.ATTACK_SPEED));
        attribute.removeModifier(speed);
        attribute.addTransientModifier(new AttributeModifier(speed,100,AttributeModifier.Operation.ADD_NUMBER));
        player.setSaturatedRegenRate(LegacyFood.REGEN_TICKS);
        player.setUnsaturatedRegenRate(LegacyFood.REGEN_TICKS);
    }
    static void exempt(Set<UUID> exemptions,Set<UUID> owned,UUID peer){
        if(exemptions.add(peer))owned.add(peer);
    }
    private static void exempt(State state,UUID peer){
        if(state.player().isCollidable())
            exempt(state.player().getCollidableExemptions(),state.exemptions(),peer);
    }
    void tick(){
        clearPendingAttacks();
        for(var state:List.copyOf(states.values())){
            Room room=state.room();
            Player player=state.player();
            if(state.generation()!=room.generation||active(player)!=room)restore(player);
        }
        for(var player:plugin.pvp.fighters()){
            Room room=active(player);
            if(room!=null)apply(player,room);
        }
    }
    void restore(Player player){
        UUID id=player.getUniqueId();
        clearFloor(player);
        State state=states.get(id);
        // Late death/world events for the old body must not clear its replacement.
        if(state!=null&&state.player()!=player)return;
        states.remove(id);
        lastUtilityHit.remove(id);
        if(state==null)return;
        var original=state.player();
        original.getCollidableExemptions().removeAll(state.exemptions());
        for(UUID peer:state.room().members.keySet()){
            State other=states.get(peer);
            if(other!=null&&other.room()==state.room()&&other.exemptions().remove(id))
                other.player().getCollidableExemptions().remove(id);
        }
        var attribute=original.getAttribute(Attribute.ATTACK_SPEED);
        if(attribute!=null)attribute.removeModifier(speed);
        if(original.getSaturatedRegenRate()==LegacyFood.REGEN_TICKS)original.setSaturatedRegenRate(state.saturated());
        if(original.getUnsaturatedRegenRate()==LegacyFood.REGEN_TICKS)original.setUnsaturatedRegenRate(state.unsaturated());
    }
    void close(){
        clearPendingAttacks();
        for(var state:List.copyOf(states.values()))restore(state.player());
        lastUtilityHit.clear();
    }
    @EventHandler public void quit(PlayerQuitEvent e){restore(e.getPlayer());}
    @EventHandler public void changedWorld(PlayerChangedWorldEvent e){restore(e.getPlayer());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void death(PlayerDeathEvent e){restore(e.getEntity());}

    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void regain(EntityRegainHealthEvent e){
        if(e.getRegainReason()!=EntityRegainHealthEvent.RegainReason.SATIATED||!(e.getEntity() instanceof Player p))return;
        Room room=active(p);
        if(room!=null)LegacyFood.regain(room,e);
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void exhaust(EntityExhaustionEvent e){
        if(e.getEntity() instanceof Player p){
            Room room=active(p);
            if(room!=null)LegacyFood.exhaust(room,e);
        }
    }
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void consume(PlayerItemConsumeEvent e){
        Room room=active(e.getPlayer());
        if(room!=null)LegacyFood.consume(room,e);
    }
    @EventHandler(ignoreCancelled=true)
    public void cooldown(PlayerItemGroupCooldownEvent e){
        if(e.getCooldownGroup().equals(NamespacedKey.minecraft("ender_pearl"))&&active(e.getPlayer())!=null)e.setCancelled(true);
    }

    // Total melee damage includes the player's one base point. Copper and netherite
    // use the stone and diamond tiers. Axes intentionally follow Arena's fixed rule.
    private static final int AXE_DAMAGE=6;
    static boolean axe(Material type){return type.name().endsWith("_AXE");}
    static int baseDamage(Material type){
        if(axe(type))return AXE_DAMAGE;
        return switch(type){
            case WOODEN_SWORD,GOLDEN_SWORD,IRON_PICKAXE,DIAMOND_SHOVEL,NETHERITE_SHOVEL -> 5;
            case STONE_SWORD,COPPER_SWORD,DIAMOND_PICKAXE,NETHERITE_PICKAXE -> 6;
            case IRON_SWORD -> 7;
            case DIAMOND_SWORD,NETHERITE_SWORD -> 8;
            case STONE_PICKAXE,COPPER_PICKAXE,IRON_SHOVEL -> 4;
            case WOODEN_PICKAXE,GOLDEN_PICKAXE,STONE_SHOVEL,COPPER_SHOVEL -> 3;
            case WOODEN_SHOVEL,GOLDEN_SHOVEL -> 2;
            default -> 1;
        };
    }
    // Keep the existing no-effect calculation entry point. A modern critical,
    // custom attribute or charge value must never leak in via the original amount.
    static double weaponDamage(Material type,int sharpness,boolean crit,double original){
        return weaponDamage(type,sharpness,crit,0,0);
    }
    static double weaponDamage(Material type,int sharpness,boolean crit,int strength,int weakness){
        if(axe(type))return AXE_DAMAGE;
        // 1.8 applies weakness additively, strength multiplicatively, and only
        // multiplies physical damage on a crit. Sharpness is added afterwards.
        double raw=Math.max(0,baseDamage(type)-.5*Math.max(0,weakness))*(1+1.3*Math.max(0,strength));
        return raw*(crit?1.5:1)+1.25*Math.max(0,sharpness);
    }
    static boolean critical(double fall,boolean ground,boolean climbing,boolean water,boolean blind,boolean riding){
        return fall>0&&!ground&&!climbing&&!water&&!blind&&!riding;
    }
    private static int level(Player player,PotionEffectType type){
        var effect=player.getPotionEffect(type);
        return effect==null?0:effect.getAmplifier()+1;
    }
    private static double meleeDamage(Player player){
        var item=player.getInventory().getItemInMainHand();
        if(axe(item.getType()))return AXE_DAMAGE;
        boolean crit=critical(player.getFallDistance(),((LivingEntity)player).isOnGround(),player.isClimbing(),
                player.isInWater(),player.hasPotionEffect(PotionEffectType.BLINDNESS),player.isInsideVehicle());
        return weaponDamage(item.getType(),item.getEnchantmentLevel(Enchantment.SHARPNESS),crit,
                level(player,PotionEffectType.STRENGTH),level(player,PotionEffectType.WEAKNESS));
    }
    static void prepareWeapon(ItemStack item){
        Material type=item.getType();
        if(baseDamage(type)==1&&!type.name().endsWith("_HOE"))return;
        // Only adapt the issued copy. Retain mining data, durability, enchantments,
        // item models and every unrelated attribute (including its display mode).
        var attributes=ItemAttributeModifiers.itemAttributes();
        var existing=item.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        if(existing!=null)for(var entry:existing.modifiers()){
            var attr=entry.attribute();
            if(attr==Attribute.ATTACK_DAMAGE||attr==Attribute.ATTACK_SPEED||attr==Attribute.SWEEPING_DAMAGE_RATIO)continue;
            attributes.addModifier(attr,entry.modifier(),entry.modifier().getSlotGroup(),entry.display());
        }
        if(baseDamage(type)>1)attributes.addModifier(Attribute.ATTACK_DAMAGE,new AttributeModifier(
                NamespacedKey.minecraft("base_attack_damage"),baseDamage(type)-1,
                AttributeModifier.Operation.ADD_NUMBER,EquipmentSlotGroup.MAINHAND));
        item.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS,attributes);
        if(axe(type))item.setData(DataComponentTypes.WEAPON,Weapon.weapon()
                .itemDamagePerAttack(2).disableBlockingForSeconds(0));
    }
    static double blockDamage(double amount){return Math.min(amount,(amount+1)*.5);}
    static double armorFraction(double points){return Math.clamp(points,0D,20D)*.04;}
    static boolean block(Player player,Room room){
        return room.pvp.legacy().block()&&usingSword(player)
                &&player.getActiveItem().getType()==player.getInventory().getItemInMainHand().getType();
    }
    private static boolean usingSword(Player player){
        return player.hasActiveItem()&&player.getActiveItemHand()==EquipmentSlot.HAND&&sword(player.getActiveItem().getType());
    }

    // Modern Player.attack drops zero attack damage before the Bukkit damage event.
    // LivingEntity also checks the last hit before firing the event. A temporary
    // floor lets a stronger legacy hit reach those checks without clearing immunity
    // or attacking twice. The accepted event below still owns the exact damage.
    static double floorBonus(double current,double required,double previous,int weakness){
        if(required<=previous||current>previous)return 0;
        // AttributeInstance clamps negative values to zero before getValue().
        double clipped=current<=0?4D*Math.max(0,weakness):0;
        return Math.max(0,required-current)+clipped;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void beforeAttack(PrePlayerAttackEntityEvent e){
        Player player=e.getPlayer();
        clearFloor(player);
        if(!e.willAttack()||!(e.getAttacked() instanceof Player victim))return;
        Room room=active(player);
        if(room==null||active(victim)!=room||!validTarget(room,player.getUniqueId(),victim.getUniqueId()))return;
        apply(player,room);
        var attribute=player.getAttribute(Attribute.ATTACK_DAMAGE);
        if(attribute==null)return;
        double current=attribute.getValue();
        double previous=victim.getNoDamageTicks()>victim.getMaximumNoDamageTicks()/2?victim.getLastDamage():0;
        if(current>previous)return;
        double bonus=floorBonus(current,meleeDamage(player),previous,level(player,PotionEffectType.WEAKNESS));
        if(bonus<=0)return;
        attribute.addTransientModifier(new AttributeModifier(attackFloor,bonus,AttributeModifier.Operation.ADD_NUMBER));
        pendingAttacks.put(player.getUniqueId(),player);
    }
    private void clearFloor(Player player){
        if(pendingAttacks.get(player.getUniqueId())!=player)return;
        pendingAttacks.remove(player.getUniqueId());
        var attribute=player.getAttribute(Attribute.ATTACK_DAMAGE);
        if(attribute!=null)attribute.removeModifier(attackFloor);
    }
    private void clearPendingAttacks(){
        if(!pendingAttacks.isEmpty())for(Player player:List.copyOf(pendingAttacks.values()))clearFloor(player);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void finishAttack(EntityDamageByEntityEvent e){
        if(e.getDamager() instanceof Player player)clearFloor(player);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void hit(EntityDamageEvent e){
        if(!(e.getEntity() instanceof Player victim))return;
        Room room=active(victim);
        if(room==null)return;
        if(e.getCause()==DamageCause.ENTITY_SWEEP_ATTACK){e.setCancelled(true);return;}
        if(e instanceof EntityDamageByEntityEvent hit&&hit.getDamager() instanceof Player attacker
                &&e.getCause()==DamageCause.ENTITY_ATTACK&&DamageType.PLAYER_ATTACK.equals(e.getDamageSource().getDamageType())
                &&e.getDamageSource().getCausingEntity()==attacker){
            if(active(attacker)!=room||e.getDamage()<=0)return;
            double amount=meleeDamage(attacker);
            if(amount<=0){e.setCancelled(true);return;}
            e.setDamage(amount);
        }
        LegacyDefense.apply(e,victim,block(victim,room));
    }

    static boolean validTarget(Room room,UUID shooter,UUID victim){
        return LegacyKits.active(room)&&PvpEngine.enrolled(room,shooter)&&PvpEngine.enrolled(room,victim)
                &&!shooter.equals(victim)&&(room.friendlyFire||!Objects.equals(room.members.get(shooter),room.members.get(victim)));
    }
    @SuppressWarnings("deprecation")
    private static Vector rodImpulse(Room room,Player target,Player shooter,Projectile hook){
        var direction=hook.getVelocity();
        if(Math.hypot(direction.getX(),direction.getZ())<1e-7)
            direction=target.getLocation().toVector().subtract(shooter.getLocation().toVector());
        return room.pvp.legacy().kb().impulse(target.getVelocity(),direction,shooter.getYaw(),target.isOnGround(),true,false,0);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void hook(ProjectileHitEvent e){
        if(!(e.getEntity() instanceof FishHook hook)||!(hook.getShooter() instanceof Player owner)
                ||!(e.getHitEntity() instanceof Player victim))return;
        Room room=plugin.games.room(owner);
        if(!LegacyKits.active(room))return;
        // A cast ends on contact. Never also attach, pull on reel-in or repeat on the next tick.
        e.setCancelled(true);
        try{utilityImpact(room,victim,owner,hook);}
        finally{hook.remove();}
    }

    void utilityImpact(Room room,Player victim,Player owner,Projectile hook){
        if(!LegacyKits.active(room))return;
        UUID id=victim.getUniqueId();
        if(active(owner)!=room||active(victim)!=room||hook.getWorld()!=room.world
                ||!validTarget(room,owner.getUniqueId(),id)||plugin.games.protectedNow(room,id))return;
        int tick=Bukkit.getCurrentTick();
        Integer last=lastUtilityHit.get(id);
        if(last!=null&&tick-last<10||victim.getNoDamageTicks()>victim.getMaximumNoDamageTicks()/2)return;
        room.protection.remove(owner.getUniqueId());
        lastUtilityHit.put(id,tick);
        var motion=new RodMotion(victim);
        double damage=hook instanceof FishHook?room.pvp.legacy().rodDamage():0;
        if(damage>0){
            // One native damage call owns hurt immunity, armor, killer credit and positive-damage KB.
            victim.damage(damage,DamageSource.builder(DamageType.THROWN)
                    .withDirectEntity(hook).withCausingEntity(owner).build());
        }else{
            victim.setVelocity(victim.getVelocity().add(rodImpulse(room,victim,owner,hook)));
        }
        motion.flush(victim,room);
    }

    // A hook collides during the entity tick. Waiting for the tracker would apply ground
    // friction before the first packet. Keep the server-specific melee timing here.
    private final class RodMotion {
        private final net.minecraft.server.level.ServerPlayer handle;
        private final net.minecraft.world.phys.Vec3 previous;
        private final boolean pending;
        RodMotion(Player victim){
            handle=((CraftPlayer)victim).getHandle();
            previous=handle.getDeltaMovement();
            pending=handle.hurtMarked;
        }
        void flush(Player victim,Room room){
            if(pending||!handle.hurtMarked||active(victim)!=room)return;
            var event=new PlayerVelocityEvent(victim,victim.getVelocity());
            handle.hurtMarked=false;
            handle.setDeltaMovement(previous);
            if(!event.callEvent()||active(victim)!=room||handle.hurtMarked)return;
            var velocity=event.getVelocity();
            velocity.checkFinite();
            handle.connection.send(new ClientboundSetEntityMotionPacket(handle.getId(),CraftVector.toVec3(velocity)));
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void push(EntityKnockbackEvent e){
        if(!(e.getEntity() instanceof Player victim))return;
        Room room=active(victim);
        if(room==null)return;
        if(e.getCause()==EntityKnockbackEvent.Cause.SWEEP_ATTACK){e.setCancelled(true);return;}
        if(e instanceof EntityPushedByEntityAttackEvent hit&&hit.getPushedBy() instanceof FishHook hook
                &&hook.getShooter() instanceof Player shooter&&active(shooter)==room)
            e.setKnockback(rodImpulse(room,victim,shooter,hook));
    }
    private static final Set<String> MODERN=Set.of("entity.player.attack.strong","entity.player.attack.weak",
            "entity.player.attack.crit","entity.player.attack.sweep","entity.player.attack.nodamage",
            "entity.player.attack.knockback","item.shield.block","item.shield.break");
    static boolean mutedSound(String sound){return MODERN.contains(sound);}
}

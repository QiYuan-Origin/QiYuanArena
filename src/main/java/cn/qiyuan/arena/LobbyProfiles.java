package cn.qiyuan.arena;

import java.util.*;
import java.util.function.Consumer;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;

/** A single, temporary lobby loan per owner. Only a display travels back, never a dropped stack. */
final class LobbyProfiles implements Listener {
    private final ArenaPlugin plugin;
    private record Loan(Player holder,Player owner,int slot,ItemStack prior,ItemStack off){}
    private record Return(Player owner,ItemDisplay display,Location start,int age){}
    private final Map<UUID,Loan> loans=new HashMap<>();
    private final LobbyLoanClaims claims=new LobbyLoanClaims();
    private final Map<UUID,Return> returning=new HashMap<>();
    private final LobbyActivity activity=new LobbyActivity();
    private final Set<UUID> trainingKills=new HashSet<>();
    private final Set<UUID> trainingRespawns=new HashSet<>();
    private record View(Player viewer,Player owner,Menus.Page page,boolean available,int minutes){}
    private final Map<UUID,View> views=new HashMap<>();
    private int ticks;
    private boolean closing;
    LobbyProfiles(ArenaPlugin plugin){this.plugin=plugin;}
    boolean borrowing(Player p){return claims.borrowing(p.getUniqueId());}
    boolean inLobby(Player p){
        return p.isOnline()&&!p.isDead()&&plugin.games.room(p)==null
            &&!plugin.maps.editors.containsKey(p.getUniqueId())&&p.getWorld()==plugin.games.lobbySpawn().getWorld()
            &&p.getGameMode()!=GameMode.SPECTATOR;
    }
    long idleSeconds(Player p){
        if(!inLobby(p)){activity.leave(p.getUniqueId());return 0;}
        long now=System.nanoTime();
        activity.enter(p.getUniqueId(),now);
        return activity.idleSeconds(p.getUniqueId(),now);
    }
    boolean isIdle(Player p){
        if(!inLobby(p)){activity.leave(p.getUniqueId());return false;}
        long now=System.nanoTime();
        activity.enter(p.getUniqueId(),now);
        return activity.idle(p.getUniqueId(),now,idleLimit());
    }
    boolean startAfk(Player p){
        if(!inLobby(p))return false;
        activity.startAfk(p.getUniqueId(),System.nanoTime());
        refreshViews();
        return true;
    }
    boolean forceIdle(Player p){return startAfk(p);}
    private int idleLimit(){return Math.max(1,plugin.getConfig().getInt("lobby.profile.idle-seconds",600));}
    int idleLimitSeconds(){return idleLimit();}
    @EventHandler(priority=EventPriority.MONITOR)
    public void playerInput(PlayerInputEvent event){
        var input=event.getInput();
        if(inLobby(event.getPlayer()))activity.movement(event.getPlayer().getUniqueId(),System.nanoTime(),
                input.isForward(),input.isBackward(),input.isLeft(),input.isRight());
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void playerAnimation(PlayerAnimationEvent event){
        if(inLobby(event.getPlayer())&&(event.getAnimationType()==PlayerAnimationType.ARM_SWING
                ||event.getAnimationType()==PlayerAnimationType.OFF_ARM_SWING))
            activity.swing(event.getPlayer().getUniqueId(),System.nanoTime());
    }
    boolean protectTrainingDeath(PlayerDeathEvent event){
        UUID id=event.getEntity().getUniqueId();
        if(!trainingKills.remove(id))return false;
        trainingRespawns.add(id);
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.deathMessage(null);
        Bukkit.getScheduler().runTask(plugin,()->{
            if(event.isCancelled())trainingRespawns.remove(id);
        });
        return true;
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void respawn(PlayerRespawnEvent event){
        UUID id=event.getPlayer().getUniqueId();
        if(!trainingRespawns.remove(id))return;
        event.setRespawnLocation(plugin.games.lobbySpawn());
        Player player=event.getPlayer();
        Bukkit.getScheduler().runTask(plugin,()->{
            restoreFullStatus(player);
            activity.leave(player.getUniqueId());
        });
    }
    private void restoreFullStatus(Player player){
        if(!player.isOnline())return;
        var maxHealth=player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if(maxHealth!=null)player.setHealth(maxHealth.getValue());
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setExhaustion(0.0f);
        player.setRemainingAir(player.getMaximumAir());
        player.setFireTicks(0);
        player.setFreezeTicks(0);
        player.setFallDistance(0);
        player.setNoDamageTicks(0);
    }
    private boolean nearby(Player p,Player owner){
        double distance=Math.max(1,plugin.getConfig().getDouble("lobby.profile.return-distance",16));
        return p!=owner&&inLobby(p)&&inLobby(owner)&&p.canSee(owner)&&p.getLocation().distanceSquared(owner.getLocation())<=distance*distance;
    }
    private boolean available(Player p,Player owner){return !borrowing(p)&&!claims.ownerUnavailable(owner.getUniqueId())&&isIdle(owner);}
    boolean inspect(Player p,Player owner){
        if(!p.hasPermission("arena.use")||!nearby(p,owner))return false;
        var old=views.get(p.getUniqueId());
        if(old!=null&&old.owner==owner&&p.getOpenInventory().getTopInventory().getHolder()==old.page)return true;
        show(p,owner);return true;
    }
    static Map<String,Object> profileValues(String player,int ticks,int kills,int deaths,int wins,int losses,int draws){
        int minutes=Math.max(0,ticks)/1200;
        var time=minutes==0?"不足 1 分钟":minutes<60?minutes+" 分钟":minutes/60+" 小时 "+minutes%60+" 分钟";
        long matches=(long)wins+losses+draws;
        String rate=matches==0?"暂无对局":String.format(Locale.ROOT,"%.1f%%",wins*100.0/matches);
        return Map.of("player",player,"playtime",time,"kills",kills,"deaths",deaths,"kd",Hud.kd(kills,deaths),
                "matches",matches,"wins",wins,"losses",losses,"draws",draws,"winrate",rate);
    }
    private void show(Player p,Player owner){
        int played=owner.getStatistic(Statistic.PLAY_ONE_MINUTE);
        var hud=plugin.hud;
        var values=new HashMap<>(profileValues(Nicknames.name(owner),played,hud.count(owner,"kills"),hud.count(owner,"deaths"),
                hud.count(owner,"wins"),hud.count(owner,"losses"),hud.count(owner,"draws")));
        values.putAll(plugin.settings.summary(owner));
        var menu=plugin.menus;var page=menu.page(p,45,"arena-profile",values);
        page.profileValues=values;
        boolean available=available(p,owner);
        for(String name:List.of("info","stats","settings","results","mace")){
            if(name.equals("mace")&&!available)continue;
            var cfg=Objects.requireNonNull(plugin.files.menus.getConfigurationSection("profile."+name));
            var icon=menu.item(Material.valueOf(cfg.getString("material","PAPER")),cfg.getString("name",""),cfg.getStringList("lore"),values);
            Consumer<InventoryClickEvent> click=switch(name){
                case "mace" -> e->borrow(p,owner);
                case "settings" -> e->showSettings(p,owner);
                default -> null;
            };
            if(name.equals("info")&&icon.getType()==Material.PLAYER_HEAD)
                menu.putPlayerHead(page,cfg.getInt("slot"),owner,icon,click);
            else menu.put(page,cfg.getInt("slot"),icon,click);
        }
        menu.show(p,page);
        if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page actual&&actual.kind.equals("arena-profile"))
            views.put(p.getUniqueId(),new View(p,owner,actual,available,played/1200));
    }
    private void showSettings(Player viewer,Player owner){
        if(!viewer.hasPermission("arena.use")||!nearby(viewer,owner)){profileUnavailable(viewer,owner);return;}
        plugin.settings.showProfile(viewer,owner,()->{
            if(!inspect(viewer,owner))profileUnavailable(viewer,owner);
        });
    }
    private void profileUnavailable(Player viewer,Player owner){
        viewer.closeInventory();
        plugin.text.send(viewer,"profile-unavailable",Map.of("player",Nicknames.name(owner)));
    }
    private void refreshViews(){
        for(var view:List.copyOf(views.values())){
            var p=view.viewer;
            if(!p.isOnline()||p.getOpenInventory().getTopInventory().getHolder()!=view.page){views.remove(p.getUniqueId());continue;}
            if(!nearby(p,view.owner)){p.closeInventory();views.remove(p.getUniqueId());continue;}
            if(view.available!=available(p,view.owner)||!Nicknames.name(view.owner).equals(view.page.profileValues.get("player"))
                    ||ticks%20==0&&view.minutes!=view.owner.getStatistic(Statistic.PLAY_ONE_MINUTE)/1200)
                show(p,view.owner);
        }
    }
    private void borrow(Player p,Player owner){
        if(!nearby(p,owner)||!p.hasPermission("arena.use")||!isIdle(owner)){p.closeInventory();return;}
        var inv=p.getInventory();int slot=inv.getHeldItemSlot();
        var before=inv.getItem(slot);var off=inv.getItemInOffHand();
        UUID holderId=p.getUniqueId(),ownerId=owner.getUniqueId();
        var loan=new Loan(p,owner,slot,before==null?null:before.clone(),off.clone());
        var mace=new ItemStack(Material.MACE);
        mace.editMeta(meta->{
            // Providing a custom attribute list replaces all item defaults, including damage.
            for(var entry:Material.MACE.getDefaultAttributeModifiers(EquipmentSlot.HAND).entries())
                if(!entry.getKey().equals(Attribute.ATTACK_SPEED))meta.addAttributeModifier(entry.getKey(),entry.getValue());
            meta.addAttributeModifier(Attribute.ATTACK_SPEED,new AttributeModifier(
                    NamespacedKey.minecraft("base_attack_speed"),10.0-4.0,
                    AttributeModifier.Operation.ADD_NUMBER,EquipmentSlotGroup.MAINHAND));
        });
        mace.addUnsafeEnchantment(Enchantment.DENSITY,10);
        var wind=new ItemStack(Material.WIND_CHARGE,64);
        plugin.hotbar.markLoan(mace,"mace");plugin.hotbar.markLoan(wind,"wind");
        if(!claims.claim(holderId,ownerId)){p.closeInventory();return;}
        loans.put(holderId,loan);
        try {
            p.closeInventory();
            // InventoryCloseEvent can synchronously change worlds or release the hotbar.
            if(loans.get(holderId)!=loan)return;
            if(!nearby(p,owner)||!isIdle(owner)||inv.getHeldItemSlot()!=slot){
                loans.remove(holderId,loan);
                claims.cancel(holderId,ownerId);
                return;
            }
            // Extend the existing crash-recovery record only for slots not already covered.
            var file=plugin.hotbar.file(p);
            var backup=file.isFile()?YamlConfiguration.loadConfiguration(file):new YamlConfiguration();
            for(int i:new int[]{slot,40})if(!backup.contains(""+i)){
                var original=inv.getItem(i);backup.set(""+i,original==null?new ItemStack(Material.AIR):original.clone());
            }
            FilesConfig.atomic(file,backup);
            inv.setItem(slot,mace);inv.setItemInOffHand(wind);
        } catch (RuntimeException exception) {
            loans.remove(holderId,loan);
            claims.cancel(holderId,ownerId);
            inv.setItem(slot,before==null?null:before.clone());
            inv.setItemInOffHand(off.clone());
            throw exception;
        }
        refreshViews();
    }
    private boolean activeLoan(Player holder,Loan loan){
        var inventory=holder.getInventory();
        return holder.hasPermission("arena.use")&&nearby(holder,loan.owner)&&isIdle(loan.owner)
                &&inventory.getHeldItemSlot()==loan.slot
                &&plugin.hotbar.loan(inventory.getItem(loan.slot),"mace")
                &&inventory.getItem(loan.slot).getType()==Material.MACE;
    }
    boolean validWind(Player player,ItemStack item){
        var loan=loans.get(player.getUniqueId());
        return loan!=null&&activeLoan(player,loan)&&item!=null&&item.getType()==Material.WIND_CHARGE
                &&plugin.hotbar.loan(item,"wind");
    }
    Object activeToken(Player player){
        var loan=loans.get(player.getUniqueId());
        return loan!=null&&activeLoan(player,loan)?loan:null;
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void protectLoanClick(InventoryClickEvent event){
        if(!(event.getWhoClicked() instanceof Player player)||!borrowing(player))return;
        var inventory=player.getInventory();
        boolean touchesLoan=plugin.hotbar.loan(event.getCurrentItem())||plugin.hotbar.loan(event.getCursor());
        int hotbarButton=event.getHotbarButton();
        if(hotbarButton>=0&&hotbarButton<9)touchesLoan|=plugin.hotbar.loan(inventory.getItem(hotbarButton));
        if(event.getClick()==ClickType.SWAP_OFFHAND)
            touchesLoan|=plugin.hotbar.loan(inventory.getItemInMainHand())||plugin.hotbar.loan(inventory.getItemInOffHand());
        if(touchesLoan)event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void protectLoanDrag(InventoryDragEvent event){
        if(!(event.getWhoClicked() instanceof Player player)||!borrowing(player))return;
        if(plugin.hotbar.loan(event.getOldCursor())||event.getRawSlots().stream()
                .map(event.getView()::getItem).anyMatch(plugin.hotbar::loan))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void switchSlot(PlayerItemHeldEvent e){if(e.getNewSlot()!=e.getPreviousSlot())recall(e.getPlayer());}
    @EventHandler public void disconnect(PlayerQuitEvent e){depart(e.getPlayer());}
    @EventHandler public void changeWorld(PlayerChangedWorldEvent e){depart(e.getPlayer());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void death(PlayerDeathEvent event){
        Player dead=event.getEntity();
        var loan=loans.get(dead.getUniqueId());
        if(loan!=null){
            // Lobby inventory is protected. The overlay recovery file still owns the two
            // originals, so adding them to death drops would duplicate them on respawn.
            event.getDrops().clear();
            event.setKeepInventory(true);
            recall(dead);
        }
        for(var active:List.copyOf(loans.values()))if(active.owner.getUniqueId().equals(dead.getUniqueId()))recall(active.holder);
    }
    private void depart(Player p){
        UUID id=p.getUniqueId();
        views.remove(id);activity.leave(id);trainingKills.remove(id);trainingRespawns.remove(id);recall(p);
        for(var l:List.copyOf(loans.values()))if(l.owner==p)recall(l.holder);
        finish(p,false);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void smash(EntityDamageByEntityEvent event){
        if(!(event.getDamager() instanceof Player p))return;
        var loan=loans.get(p.getUniqueId());if(loan==null)return;
        event.setCancelled(true);
        if(event.getCause()!=EntityDamageEvent.DamageCause.ENTITY_ATTACK
                &&event.getCause()!=EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)return;
        if(!activeLoan(p,loan)){recall(p);return;}
        if(event.getEntity()!=loan.owner)return;
        boolean heavy=p.getFallDistance()>1.5;
        var at=loan.owner.getLocation();
        at.getWorld().playSound(at,heavy?Sound.ITEM_MACE_SMASH_GROUND_HEAVY:Sound.ITEM_MACE_SMASH_GROUND,.9f,1f);
        at.getWorld().spawnParticle(Particle.GUST,at.clone().add(0,.35,0),heavy?6:2,.4,.1,.4,0);
        if(heavy)p.setFallDistance(0);
        UUID ownerId=loan.owner.getUniqueId();
        trainingKills.add(ownerId);
        try{loan.owner.setHealth(0);}
        finally{Bukkit.getScheduler().runTask(plugin,()->trainingKills.remove(ownerId));}
        recall(p);
    }
    void recall(Player p){
        var l=loans.remove(p.getUniqueId());if(l==null)return;
        claims.releaseHolder(p.getUniqueId());
        var inv=p.getInventory();
        if(plugin.hotbar.loan(inv.getItem(l.slot))||inv.getItem(l.slot)==null)inv.setItem(l.slot,l.prior);
        if(plugin.hotbar.loan(inv.getItemInOffHand())||inv.getItemInOffHand().isEmpty())inv.setItemInOffHand(l.off);
        if(closing||!inLobby(l.owner)||l.owner.getWorld()!=p.getWorld()){
            claims.finishOwner(l.owner.getUniqueId());return;
        }
        var start=p.getEyeLocation().add(0,-.25,0);
        try {
            var display=p.getWorld().spawn(start,ItemDisplay.class,d->{
                d.setPersistent(false);d.setGravity(false);d.setTeleportDuration(1);
                d.setItemStack(new ItemStack(Material.MACE));d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
            });
            returning.put(l.owner.getUniqueId(),new Return(l.owner,display,start,0));
        } catch (RuntimeException exception) {
            claims.finishOwner(l.owner.getUniqueId());
            throw exception;
        }
    }
    private void finish(Player p,boolean sound){
        var flight=returning.remove(p.getUniqueId());if(flight==null)return;
        flight.display.remove();claims.finishOwner(p.getUniqueId());
        if(sound){
            double radius=Math.max(1,plugin.getConfig().getDouble("lobby.profile.pickup-radius",12));
            for(var observer:p.getWorld().getPlayers())if(observer.getLocation().distanceSquared(p.getLocation())<=radius*radius)
                observer.playSound(p.getLocation(),Sound.ENTITY_ITEM_PICKUP,.8f,1f);
        }
    }
    void tick(){
        long now=System.nanoTime();
        for(Player player:Bukkit.getOnlinePlayers()){
            if(inLobby(player)){
                activity.enter(player.getUniqueId(),now);
                var input=player.getCurrentInput();
                activity.movement(player.getUniqueId(),now,input.isForward(),input.isBackward(),input.isLeft(),input.isRight());
            }
            else activity.leave(player.getUniqueId());
        }
        if(++ticks%5==0&&!views.isEmpty())refreshViews();
        for(var l:List.copyOf(loans.values()))if(!activeLoan(l.holder,l))recall(l.holder);
        for(var f:List.copyOf(returning.values())){
            if(!inLobby(f.owner)||!f.display.isValid()||f.owner.getWorld()!=f.start.getWorld()){finish(f.owner,false);continue;}
            int age=f.age+1;
            if(age>22){finish(f.owner,true);refreshViews();continue;}
            double t=Math.clamp((age-5)/17.0,0,1);
            var pos=f.start.clone().add(f.owner.getEyeLocation().subtract(f.start).toVector().multiply(t));
            pos.add(0,age<=5?-.045*age*age:-1.125*(1-t)+1.8*Math.sin(t*Math.PI),0);
            pos.setYaw(age*24f);f.display.teleport(pos);
            returning.put(f.owner.getUniqueId(),new Return(f.owner,f.display,f.start,age));
        }
    }
    void close(){
        closing=true;
        for(var l:List.copyOf(loans.values()))recall(l.holder);
        for(var f:List.copyOf(returning.values()))finish(f.owner,false);
        views.clear();trainingKills.clear();trainingRespawns.clear();
        for(Player player:Bukkit.getOnlinePlayers())activity.leave(player.getUniqueId());
    }
}

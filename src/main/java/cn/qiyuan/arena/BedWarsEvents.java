package cn.qiyuan.arena;

import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.Bed;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.util.BlockVector;

/** World edits belong to one live copy. Only accepted actions consume spawn protection. */
final class BedWarsEvents implements Listener {
    private final ArenaPlugin plugin;
    BedWarsEvents(ArenaPlugin plugin){this.plugin=plugin;}

    static boolean spawnProtected(int x,int y,int z){
        // Fractional spawns -30.5 and 30.5 stand in columns -31 and 30.
        return y>=64&&y<=66&&z>=2&&z<=4&&(x>=-32&&x<=-30||x>=29&&x<=31);
    }
    private static boolean live(Room r,Player player){
        return BedWars.active(r)&&!r.preparing()&&!r.settling&&Events.fighter(r,player)
                &&!r.exited.contains(player.getUniqueId());
    }
    static boolean placeable(int team,Material material,int x,int y,int z){
        return (team==0&&material==Material.RED_WOOL||team==1&&material==Material.BLUE_WOOL)
                &&BedWars.inside(x,y,z)&&BedWars.bedTeam(x,y,z)<0&&!spawnProtected(x,y,z);
    }
    static boolean canPlace(Room r,BlockPlaceEvent e){
        Block b=e.getBlockPlaced();
        return live(r,e.getPlayer())&&r.placingAllowed()&&e.canBuild()&&!(e instanceof BlockMultiPlaceEvent)
                &&r.world==b.getWorld()&&e.getBlockReplacedState().getType().isAir()
                &&placeable(r.members.get(e.getPlayer().getUniqueId()),b.getType(),b.getX(),b.getY(),b.getZ());
    }
    private static int objective(Block b){
        return BedWars.bedTeam(b.getX(),b.getY(),b.getZ());
    }
    private static Material bedMaterial(int team){return team==0?Material.RED_BED:Material.BLUE_BED;}
    static boolean bedPresent(Room r,int team){
        // A break is committed after Bukkit dispatch. Death can arrive in that same tick,
        // so use the physical pair as well as the ledger when reserving a respawn.
        int foot=team==0?-24:23;
        return r.world!=null&&r.world.getBlockAt(foot,64,3).getType()==bedMaterial(team)
                &&r.world.getBlockAt(team==0?-23:22,64,3).getType()==bedMaterial(team);
    }
    static boolean canMine(Room r,Player player,Block block){
        return live(r,player)&&canMine(r,r.members.get(player.getUniqueId()),block);
    }
    static boolean canMine(Room r,int side,Block block){
        if(!BedWars.active(r)||side<0||side>1||!r.miningAllowed()||block.getWorld()!=r.world)return false;
        int team=objective(block);
        if(team<0)return BedWars.canEdit(r,block);
        return team!=side&&BedWars.bedAlive(r,team)&&block.getType()==bedMaterial(team);
    }
    static void interact(Room r,PlayerInteractEvent e){
        // No sleeping, containers, switches, stripping logs or shearing the map. Leave
        // normal block clicks intact for native sword blocking, food and wool placement.
        if(r.preparing()||r.settling||e.getAction()==Action.PHYSICAL){e.setCancelled(true);return;}
        if(e.getAction()!=Action.RIGHT_CLICK_BLOCK)return;
        Block block=e.getClickedBlock();
        Material held=e.getMaterial();
        if(block==null||block.getWorld()!=r.world){e.setCancelled(true);return;}
        // Sneak-placing directly against an exposed bed is how a defender seals the hole.
        if(e.getPlayer().isSneaking()&&(held==Material.RED_WOOL||held==Material.BLUE_WOOL))return;
        var data=block.getBlockData();
        if(data instanceof Bed||data instanceof Openable||data instanceof Powerable
                ||block.getState(false) instanceof InventoryHolder||held==Material.SHEARS||held.name().endsWith("_AXE")
                ||held==Material.FIRE_CHARGE||held==Material.TNT)e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void bedEnter(PlayerBedEnterEvent e){
        if(BedWars.active(plugin.games.room(e.getPlayer())))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void mineStart(BlockDamageEvent e){
        Room r=plugin.games.room(e.getPlayer());
        if(!BedWars.active(r)||canMine(r,e.getPlayer(),e.getBlock()))return;
        e.setCancelled(true);
        int team=objective(e.getBlock());
        if(team>=0&&live(r,e.getPlayer())&&e.getBlock().getWorld()==r.world
                &&team==r.members.get(e.getPlayer().getUniqueId())&&BedWars.bedAlive(r,team))
            e.getPlayer().sendActionBar(plugin.text.parse(plugin.text.message("bedwars.own-bed")));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent e){
        Room r=plugin.games.room(e.getPlayer());
        if(!BedWars.active(r)||!canPlace(r,e))return;
        Block b=e.getBlockPlaced();
        r.bedBlocks.add(new BlockVector(b.getX(),b.getY(),b.getZ()));
        r.protection.remove(e.getPlayer().getUniqueId());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void mined(BlockBreakEvent e){
        Player player=e.getPlayer();
        Room r=plugin.games.room(player);
        Block b=e.getBlock();
        if(!BedWars.active(r)||!canMine(r,player,b))return;
        int team=objective(b);
        if(team<0){
            r.bedBlocks.remove(new BlockVector(b.getX(),b.getY(),b.getZ()));
            r.protection.remove(player.getUniqueId());
            return;
        }
        int generation=r.generation;
        String name=Nicknames.name(player);
        UUID id=player.getUniqueId();
        Bukkit.getScheduler().runTask(plugin,()->{
            if(e.isCancelled()||plugin.games.rooms.get(r.id)!=r
                    ||!commitBreak(r,generation,b,team,id))return;
            plugin.audio.broken(r,team);
            plugin.games.broadcast(r,"bedwars.broken",Map.of("player",name,"team",Room.teamName(team)));
            plugin.hud.update(r);
        });
    }
    static boolean commitBreak(Room r,int generation,Block broken,int team,UUID actor){
        if(!BedWars.active(r)||r.state!=Room.State.PLAYING||r.generation!=generation
                ||r.world!=broken.getWorld()||team<0||objective(broken)!=team
                ||broken.getType()==bedMaterial(team)||!r.brokenBeds.add(team))return false;
        // Vanilla normally removes both halves. A physics listener can leave the partner
        // in place, so remove only the expected bed, never a newly placed unrelated block.
        int foot=team==0?-24:23,head=team==0?-23:22;
        int partner=broken.getX()==foot?head:foot;
        Block other=r.world.getBlockAt(partner,64,3);
        if(other.getType()==bedMaterial(team))other.setType(Material.AIR,false);
        r.protection.remove(actor);
        return true;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hit(EntityDamageByEntityEvent e){
        if(!(e.getEntity() instanceof Player victim)
                ||!(e.getDamageSource().getCausingEntity() instanceof Player attacker)||attacker==victim)return;
        Room r=plugin.games.room(attacker);
        if(live(r,attacker)&&Events.fighter(r,victim))r.protection.remove(attacker.getUniqueId());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void item(ItemSpawnEvent e){
        World world=e.getLocation().getWorld();
        for(Room r:plugin.games.rooms.values())if(r.world==world&&BedWars.active(r)){
            e.setCancelled(true);
            return;
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void teleport(PlayerTeleportEvent e){move(e);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void move(PlayerMoveEvent e){
        if(e.getTo().getY()>=32||!e.hasChangedPosition())return;
        Player player=e.getPlayer();
        Room r=plugin.games.room(player);
        if(!live(r,player)||e.getTo().getWorld()!=r.world)return;
        int generation=r.generation;
        // Wait for the actual movement result. A cancelled move, rescue teleport or world
        // swap must not kill anyone. Native void damage preserves recent knockback credit.
        Bukkit.getScheduler().runTask(plugin,()->{
            if(e.isCancelled()||!player.isOnline()||plugin.games.room(player)!=r
                    ||r.generation!=generation||!live(r,player)||player.getY()>=32)return;
            voidDeath(r,player);
        });
    }

    static void voidDeath(Room room,Player player){
        if(player.getY()<32&&live(room,player))
            player.damage(1000,DamageSource.builder(DamageType.OUT_OF_WORLD).build());
    }
}

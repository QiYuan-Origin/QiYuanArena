package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;

/** Built-in loadouts share the existing Arena room, map-copy and recovery lifecycle. */
final class Duels implements Listener {
    private final ArenaPlugin plugin;
    private final Map<Room,ArenaBounds> boundaries=new IdentityHashMap<>();
    private ConfigurationSection boundarySource;
    Duels(ArenaPlugin plugin){this.plugin=plugin;}

    void play(Player p,Room.Duel kind){
        Menus.require(p,"arena.create");Menus.require(p,"arena.duel."+kind.name().toLowerCase(Locale.ROOT));
        if(kind==Room.Duel.CUSTOM)throw new IllegalArgumentException("请选择剑斗或闪光决斗。");
        if(plugin.games.room(p)!=null)throw new IllegalArgumentException("请先离开当前房间。");
        if(plugin.parties.group(p.getUniqueId()).size()!=1)throw new IllegalArgumentException("一对一决斗请先离开小队。");
        for(Room r:plugin.games.rooms.values()){
            if(r.matchMode<0&&!r.privateRoom&&r.waiting()&&r.duel==kind&&r.members.size()<2&&plugin.games.duelMapAvailable(r.map)){
                plugin.games.join(p,r);plugin.menus.room(p,r);return;
            }
        }
        String map=plugin.games.nextDuelMap();
        Room r=plugin.games.createRoom(p,false);
        try{
            r.duel=kind;r.teams=2;r.teamSize=1;r.mode=Room.Mode.ELIMINATION;
            r.map=map;r.anyMap=true;r.build=false;r.friendlyFire=false;r.kit="";r.customKit=null;r.preset="";
            r.roundsToWin=MatchFlow.defaultWins(plugin.getConfig(),kind.name().toLowerCase(Locale.ROOT));
            r.roundSeconds=Room.limit(plugin.getConfig().getInt("duels.round-seconds",Room.MAX_SECONDS));
            plugin.games.changed(r);plugin.menus.room(p,r);
        }catch(RuntimeException e){plugin.games.leave(p,true);throw e;}
    }
    ItemStack[] kit(Room r){return r.duel==Room.Duel.FLASH?plugin.flash.kit(r.flashLoadout):plugin.loadouts.base("sword");}
    ItemStack[] swordKit(){
        ItemStack[] items=new ItemStack[41];
        ConfigurationSection config=plugin.getConfig().getConfigurationSection("duels.sword-kit");
        if(config==null)throw new IllegalStateException("剑斗装备配置缺失。");
        for(String key:config.getKeys(false)){
            int slot=Integer.parseInt(key);if(slot<0||slot>=items.length)throw new IllegalArgumentException("剑斗装备槽位必须为 0～40。");
            ConfigurationSection entry=Objects.requireNonNull(config.getConfigurationSection(key));
            Material material=Material.matchMaterial(entry.getString("material",""));
            if(material==null||!material.isItem()||material.isAir())throw new IllegalArgumentException("剑斗装备材质无效："+key);
            ItemStack item=new ItemStack(material,Math.clamp(entry.getInt("amount",1),1,material.getMaxStackSize()));
            ConfigurationSection enchants=entry.getConfigurationSection("enchantments");
            if(enchants!=null)for(String enchant:enchants.getKeys(false)){
                NamespacedKey enchantKey=NamespacedKey.fromString(enchant.toLowerCase(Locale.ROOT));
                Enchantment value=enchantKey==null?null:io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.ENCHANTMENT).get(enchantKey);
                if(value==null)throw new IllegalArgumentException("剑斗附魔无效："+enchant);
                int level=enchants.getInt(enchant);if(level<1||level>value.getMaxLevel()||!value.canEnchantItem(item))throw new IllegalArgumentException("剑斗附魔等级或物品不匹配："+enchant);
                item.addEnchantment(value,level);
            }
            items[slot]=item;
        }
        return items;
    }
    void equip(Player p,Room r){if(r.duel==Room.Duel.FLASH)plugin.flashRuntime.equip(p,r);}
    void beginRound(Room r){plugin.flashRuntime.begin(r);}
    void cleanup(Player p,Room r){if(LegacyKits.active(r))plugin.pvp.legacy.restore(p);if(r.duel==Room.Duel.FLASH)plugin.flashRuntime.cleanup(p,r);else plugin.flashRuntime.clearPersonalFlash(p);}
    void cleanup(Room r){
        if(r.monsterWave!=null){r.monsterWave.close();r.monsterWave=null;}
        r.preparation=null;
        boundaries.remove(r);
        if(r.duel!=Room.Duel.FLASH)for(UUID id:r.members.keySet()){
            Player player=Bukkit.getPlayer(id);
            if(player!=null)plugin.flashRuntime.clearPersonalFlash(player);
        }
        plugin.flashRuntime.end(r);
    }
    void close(){boundaries.clear();}

    ArenaBounds bounds(Room r){
        // reloadConfig replaces the configuration object. Never keep stale limits after /arena reload.
        ConfigurationSection current=plugin.getConfig();
        if(boundarySource!=current){boundaries.clear();boundarySource=current;}
        return boundaries.computeIfAbsent(r,room->matchBounds(room,
                current.getConfigurationSection("duels.boundaries."+room.map),room.world.getMinHeight(),room.world.getMaxHeight()));
    }
    static boolean uhcGeometry(ConfigurationSection config){return uhcGeometry(config,false);}
    static boolean uhcGeometry(ConfigurationSection config,boolean square){
        if(config==null||BedWars.island(config.getName())||!config.getBoolean("enabled",true)
                ||!Double.isFinite(config.getDouble("min-y",Double.NaN)))return false;
        String shape=config.getString("shape","circle");
        boolean rectangle="rectangle".equalsIgnoreCase(shape);
        if(!rectangle){
            if("square".equalsIgnoreCase(shape)){
                if(!square&&!Games.newCourt(config.getName()))return false;
            }else if(square||!"circle".equalsIgnoreCase(shape))return false;
        }
        // An implicit default radius is not enough to authorize UHC building on an unconfigured court.
        double radius=config.getDouble("radius",Double.NaN);
        double rx=rectangle?config.getDouble("radius-x",radius):radius;
        double rz=rectangle?config.getDouble("radius-z",radius):radius;
        return rx>0&&Double.isFinite(rx)&&rz>0&&Double.isFinite(rz);
    }
    static ArenaBounds matchBounds(Room room,ConfigurationSection geometry,int minHeight,int maxHeight){
        if(PitMap.active(room)){
            PitMap pit=Objects.requireNonNull(room.pit,"卡坑地图尺寸缺失。");
            pit.validateHeight(minHeight,maxHeight);
            return pit.bounds();
        }
        OverworldMap generated=OverworldMap.parse(room.map);
        if(generated!=null)return generated.bounds(minHeight,maxHeight);
        ArenaBounds base=ArenaBounds.read(geometry,minHeight,maxHeight);
        if(!room.build||room.matchMode<0||!LegacyKits.uhc(room.matchKey))return base;
        // UHC buckets and cobblestone need the air above the arena, never its foundation.
        // Constrain this override to the instance and use the frozen team spawn heights.
        if(BedWars.island(room.map)||!uhcGeometry(geometry,base.square()))throw new IllegalArgumentException("此地图缺少 UHC 所需的场地保护范围。");
        int bottom=Math.max(base.buildMinY(),(int)Math.ceil(base.minY()));
        for(int team=0;team<room.teams;team++){
            var point=room.matchSpawns.get(team);
            if(!Maps.point(point))throw new IllegalArgumentException("地图点位缺失。");
            bottom=Math.max(bottom,(int)Math.ceil(point.get(1)));
        }
        int top=Math.min(Math.min(maxHeight-1,(int)Math.floor(base.maxY())),base.buildMaxY());
        if(bottom>top)throw new IllegalArgumentException("此地图没有可用的 UHC 搭建空间。");
        return new ArenaBounds(base.square(),base.centerX(),base.centerZ(),base.radiusX(),base.radiusZ(),
                base.minY(),base.maxY(),true,bottom,top,base.blockEdge());
    }
    boolean inside(Room r,Location point){
        return r.world!=null&&r.world==point.getWorld()&&bounds(r).allowsMovement(point,r.world.getMaxHeight());
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void move(PlayerMoveEvent e){
        if(e instanceof PlayerTeleportEvent||!e.hasChangedPosition())return;
        Player p=e.getPlayer();Room r=plugin.games.room(p);
        if(r==null||r.state!=Room.State.PLAYING||r.world==null||e.getFrom().getWorld()!=r.world)return;
        boolean fighter=r.alive.contains(p.getUniqueId());
        ArenaBounds boundary=bounds(r);
        if((!fighter&&!boundary.square())||inside(r,e.getTo()))return;
        // Use the last legal point even while airborne. A stale grounded position can be
        // on the other side of the arena, or inside terrain changed since the last jump.
        Location safe=inside(r,e.getFrom())?e.getFrom().clone():PitMap.active(r)
                ?r.pit.spawn(r,fighter?p.getUniqueId():null)
                :plugin.maps.location(r,fighter?r.members.get(p.getUniqueId()):-1);
        boolean side=!boundary.horizontal(e.getTo().getX(),e.getTo().getZ());
        if(side&&fighter&&!PitMap.active(r)){
            Location slide=plugin.pvp.windWall().slide(p,r,boundary,e.getFrom(),e.getTo());
            if(slide!=null)safe=slide;
        }
        safe.setYaw(e.getTo().getYaw());safe.setPitch(e.getTo().getPitch());
        e.setTo(safe);
        org.bukkit.util.Vector velocity=p.getVelocity();
        if(side)velocity.setX(0).setZ(0);
        else velocity.setY(0);
        p.setVelocity(velocity);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void teleport(PlayerTeleportEvent e){
        Player p=e.getPlayer();Room r=plugin.games.room(p);
        if(r==null||r.state!=Room.State.PLAYING||r.world==null)return;
        if(bounds(r).square()){
            // Covers participants, eliminated players and spectators, including pearls and plugin moves.
            // Round transitions set COPYING/RESETTING first, and leave() removes membership first.
            if(!inside(r,e.getTo()))e.setCancelled(true);
        }else if(r.alive.contains(p.getUniqueId())&&e.getTo().getWorld()==r.world&&!inside(r,e.getTo()))e.setCancelled(true);
    }
}

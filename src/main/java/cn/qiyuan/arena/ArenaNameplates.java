package cn.qiyuan.arena;

import io.netty.buffer.Unpooled;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import java.util.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.scoreboard.CraftScoreboard;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.potion.PotionEffectType;
import org.joml.Vector3f;

/** Viewer-local labels. Neither the text display nor its temporary team is registered in the world. */
final class ArenaNameplates implements Listener {
    private final ArenaPlugin plugin;
    private final Map<UUID,Map<UUID,Plate>> views=new HashMap<>();
    private int clock;
    ArenaNameplates(ArenaPlugin plugin){this.plugin=plugin;}
    private record Label(String name,String status,int hp,int gold,boolean shadow,boolean healthShadow,int team){}
    private static final class Plate {
        final Display.TextDisplay display;
        final PlayerTeam hide;
        final int targetId;
        final String entry;
        Label previous;
        int side=-1;
        boolean registered,noPush;
        int[] passengers;
        Plate(Player target){
            var player=((CraftPlayer)target).getHandle();
            targetId=player.getId();
            entry=target.getName();
            display=new Display.TextDisplay(EntityType.TEXT_DISPLAY,player.level());
            display.setBillboardConstraints(Display.BillboardConstraints.CENTER);
            display.setTransformation(new com.mojang.math.Transformation(new Vector3f(0,.32f,0),null,new Vector3f(1f),null));
            hide=new PlayerTeam(new net.minecraft.world.scores.Scoreboard(),"qa"+Integer.toUnsignedString(display.getId(),36));

            hide.getPlayers().add(entry);
        }
        // A local team colours native names even with shadow/health off. Only hide
        // the vanilla tag while this viewer has an attached replacement display.
        void send(Player viewer,Player target,Label label,int team,boolean legacy){
            var connection=((CraftPlayer)viewer).getHandle().connection;
            boolean change=side!=team||noPush!=legacy;
            if(!registered||change||(previous!=null)!=(label!=null)){
                noPush=legacy;
                hide.setCollisionRule(legacy?Team.CollisionRule.NEVER:Team.CollisionRule.ALWAYS);
                hide.setColor(color(team));
                hide.setNameTagVisibility(label==null?Team.Visibility.ALWAYS:Team.Visibility.NEVER);
                connection.send(ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(hide,!registered));
                registered=true;
                side=team;
            }
            if(label==null){
                if(previous!=null)connection.send(new ClientboundRemoveEntitiesPacket(display.getId()));
                previous=null;passengers=null;
                return;
            }
            boolean start=previous==null;
            if(start){
                var pos=target.getLocation();
                connection.send(new ClientboundAddEntityPacket(display.getId(),display.getUUID(),pos.getX(),pos.getY()+2,pos.getZ(),
                        0,0,EntityType.TEXT_DISPLAY,0,Vec3.ZERO,0));
            }
            if(!label.equals(previous)){
                display.setFlags(label.shadow||label.hp>=0&&label.healthShadow?Display.TextDisplay.FLAG_SHADOW:(byte)0);
                var line=Component.empty();
                var rows=PlateRules.nameplateLines(label.name,label.status,label.hp,label.gold);
                for(int i=0;i<rows.size();i++){
                    if(i>0)line.append(Component.literal("\n"));
                    boolean status=!label.status.isEmpty()&&i==0;
                    boolean health=label.hp>=0&&i==rows.size()-1;
                    ChatFormatting color=status?ChatFormatting.AQUA:health?ChatFormatting.RED:color(label.team);
                    boolean shadow=health?label.healthShadow:label.shadow;
                    if(health){
                        var parts=PlateRules.healthParts(label.hp,label.gold);
                        line.append(styled(parts.value(),ChatFormatting.WHITE,label.healthShadow));
                        line.append(styled(parts.heart(),ChatFormatting.RED,label.healthShadow));
                        if(!parts.absorption().isEmpty())line.append(styled(parts.absorption(),ChatFormatting.GOLD,label.healthShadow));
                    }else line.append(styled(rows.get(i),color,shadow));
                }
                display.setText(line);
                var data=start?display.getEntityData().getNonDefaultValues():display.getEntityData().packDirty();
                if(data!=null&&!data.isEmpty())connection.send(new ClientboundSetEntityDataPacket(display.getId(),data));
                previous=label;
            }
            var current=target.getPassengers();
            if(passengers!=null&&current.isEmpty()&&passengers.length==1)return;
            int[] ids=new int[current.size()+1];
            for(int i=0;i<current.size();i++)ids[i]=current.get(i).getEntityId();
            ids[current.size()]=display.getId();
            if(Arrays.equals(ids,passengers))return;
            var buf=new FriendlyByteBuf(Unpooled.buffer());
            try{
                buf.writeVarInt(targetId);buf.writeVarIntArray(ids);
                connection.send(ClientboundSetPassengersPacket.STREAM_CODEC.decode(buf));
                passengers=ids;
            }finally{buf.release();}
        }
        private static ChatFormatting color(int side){
            return side<0?ChatFormatting.WHITE:ChatFormatting.getByCode(Room.color(side).charAt(1));
        }
        // A transparent component shadow overrides the display-wide shadow flag,
        // so the centered name and health lines can use independent preferences.
        private static MutableComponent styled(String text,ChatFormatting color,boolean shadow){
            var component=Component.literal(text).withStyle(color);
            return shadow?component:component.withStyle(style->style.withoutShadow());
        }
        void remove(Player viewer){
            if(viewer==null||!viewer.isOnline())return;
            var connection=((CraftPlayer)viewer).getHandle().connection;
            if(previous!=null)connection.send(new ClientboundRemoveEntitiesPacket(display.getId()));
            connection.send(ClientboundSetPlayerTeamPacket.createRemovePacket(hide));
            var prior=((CraftScoreboard)viewer.getScoreboard()).getHandle().getPlayersTeam(entry);
            if(prior!=null)connection.send(ClientboundSetPlayerTeamPacket.createPlayerPacket(prior,entry,ClientboundSetPlayerTeamPacket.Action.ADD));
        }
    }
    void tick(){
        clock+=2;
        for(Player viewer:Bukkit.getOnlinePlayers())refresh(viewer);
    }
    void refresh(Player viewer){
        UUID uid=viewer.getUniqueId();
        var shown=views.computeIfAbsent(uid,unused->new HashMap<>());
        boolean shadow=plugin.settings.nameShadow(viewer);
        boolean healthShadow=plugin.settings.healthShadow(viewer);
        Room room=plugin.games.room(viewer);
        boolean health=room!=null&&HealthRules.enabled(plugin,room);
        boolean lobby=room==null&&plugin.profiles!=null&&plugin.profiles.inLobby(viewer);
        var active=new HashSet<UUID>();
        boolean colors=PlateRules.teamView(room,uid)&&room.world==viewer.getWorld();
        boolean noPush=PlateRules.noPush(room,uid)&&room.world==viewer.getWorld();
        if(lobby||room!=null&&(shadow||health||colors||noPush)){
            Collection<UUID> candidates=room==null?null:room.members.keySet();
            if(candidates==null){
                for(Player target:viewer.getWorld().getPlayers()){
                    if(target==viewer||!plugin.profiles.inLobby(target))continue;
                    boolean idle=plugin.profiles.isIdle(target);
                    if(!shadow&&!idle)continue;
                    String status=idle?PlateRules.frame(clock)+" 已加载了 "+PlateRules.elapsed(plugin.profiles.idleSeconds(target)):"";
                    update(viewer,target,new Label(Nicknames.name(target),status,-1,0,shadow,healthShadow,-1),-1,false,shown,active);
                }
            }else for(UUID id:candidates){
                int side=PlateRules.visibleSide(room,id);
                if(side<0)continue;
                boolean hp=health&&PlateRules.enemy(room,uid,id);
                boolean custom=(shadow||hp)&&room.alive.contains(id);
                boolean passThrough=noPush&&PlateRules.noPush(room,id);
                if(!colors&&!custom&&!passThrough)continue;
                Player target=Bukkit.getPlayer(id);
                if(target!=null){
                    String name=Nicknames.name(target);
                    Label label=custom?new Label(name,"",hp?PlateRules.health(target.getHealth()):-1,
                            hp?PlateRules.health(target.getAbsorptionAmount()):0,shadow,healthShadow,side):null;
                    update(viewer,target,label,colors?side:-1,passThrough,shown,active);
                }
            }
        }
        shown.entrySet().removeIf(e->{
            if(active.contains(e.getKey()))return false;
            e.getValue().remove(viewer);return true;
        });
        if(shown.isEmpty())views.remove(uid);
    }
    private void update(Player viewer,Player target,Label label,int side,boolean noPush,Map<UUID,Plate> shown,Set<UUID> active){
        if(target.getWorld()!=viewer.getWorld()||!viewer.canSee(target))return;
        if(label!=null&&(target==viewer||target.isDead()||!target.isValid()
                ||target.getGameMode()==GameMode.SPECTATOR||target.isSneaking()||target.isInvisible()
                ||target.hasPotionEffect(PotionEffectType.INVISIBILITY)
                ||!target.isTrackedBy(viewer)||target.getLocation().distanceSquared(viewer.getLocation())>4096))label=null;
        if(label==null&&side<0&&!noPush)return;
        UUID id=target.getUniqueId();
        active.add(id);
        Plate plate=shown.get(id);
        if(plate==null||plate.targetId!=target.getEntityId()){
            if(plate!=null)plate.remove(viewer);
            plate=new Plate(target);shown.put(id,plate);
        }
        plate.send(viewer,target,label,side,noPush);
    }
    @EventHandler public void world(PlayerChangedWorldEvent e){depart(e.getPlayer());}
    @EventHandler public void respawn(PlayerRespawnEvent e){depart(e.getPlayer());}
    void depart(Player player){
        var old=views.remove(player.getUniqueId());
        if(old!=null)old.values().forEach(p->p.remove(player));
        views.forEach((id,list)->{
            var plate=list.remove(player.getUniqueId());
            if(plate!=null)plate.remove(Bukkit.getPlayer(id));
        });
    }
    void close(){
        views.forEach((id,list)->list.values().forEach(plate->plate.remove(Bukkit.getPlayer(id))));
        views.clear();
    }
}

package cn.qiyuan.arena;

import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;

/** Personal sides on the existing two-anchor arenas. Never modify the published spawn data. */
final class FreeForAll {
    private FreeForAll(){}

    static void expand(Map<Integer,List<Double>> points,int count){
        var first=points.get(0);
        var second=points.get(1);
        if(count<2||count>8||!Maps.point(first)||!Maps.point(second))
            throw new IllegalArgumentException("自由混战需要有效的场地出生点。");
        double cx=(first.get(0)+second.get(0))*.5,cz=(first.get(2)+second.get(2))*.5;
        double dx=first.get(0)-cx,dz=first.get(2)-cz;
        if(Math.hypot(dx,dz)*2*Math.sin(Math.PI/count)<2)
            throw new IllegalArgumentException("地图出生点过近，无法安全分配自由混战位置。");
        if(count==2)return;
        for(int i=0;i<count;i++){
            double angle=2*Math.PI*i/count;
            double x=cx+dx*Math.cos(angle)-dz*Math.sin(angle);
            double z=cz+dz*Math.cos(angle)+dx*Math.sin(angle);
            double yaw=Math.toDegrees(Math.atan2(x-cx,cz-z));
            double y=first.get(1)+(second.get(1)-first.get(1))*(1-Math.cos(angle))*.5;
            points.put(i,List.of(x,y,z,yaw,0D));
        }
    }

    static void validate(Room room,Duels duels){
        // Search nearby block centres only in the disposable map. Never punch a hole in a wall.
        var chosen=new java.util.ArrayList<Location>();
        for(int i=0;i<room.teams;i++){
            List<Double> raw=room.matchSpawns.get(i);
            Location origin=new Location(room.world,raw.get(0),raw.get(1),raw.get(2),raw.get(3).floatValue(),raw.get(4).floatValue());
            Location safe=find(room,duels,chosen,origin);
            chosen.add(safe);
            room.matchSpawns.put(i,Maps.coordinates(safe));
        }
    }
    private static Location find(Room room,Duels duels,List<Location> chosen,Location origin){
        if(safe(room,duels,chosen,origin))return origin;
        for(int radius=0;radius<=4;radius++){
            for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
                if(Math.max(Math.abs(dx),Math.abs(dz))!=radius)continue;
                for(int dy:new int[]{0,1,-1,2,-2,3,-3}){
                    var point=new Location(room.world,origin.getBlockX()+dx+.5,Math.round(origin.getY())+dy,
                            origin.getBlockZ()+dz+.5,origin.getYaw(),origin.getPitch());
                    if(safe(room,duels,chosen,point))return point;
                }
            }
        }
        throw new IllegalArgumentException("这张地图没有足够的安全出生位置。");
    }
    private static boolean safe(Room room,Duels duels,List<Location> chosen,Location point){
        if(!duels.inside(room,point))return false;
        for(Location other:chosen)if(Math.hypot(other.getX()-point.getX(),other.getZ()-point.getZ())<2)return false;
        try{Maps.validateLocation(room.world,Maps.coordinates(point),true);return true;}
        catch(IllegalArgumentException invalid){return false;}
    }

    static String winner(Room room,int team){
        if(room.monsters!=null&&team==1)
            return room.monsters.side(false).flash()?"闪光怪物":"普通怪物";
        if(!room.ffa())return Room.teamName(team);
        for(var fighter:room.roundFighters)if(fighter.team()==team)return fighter.name();
        var id=room.partySplit.roster().get(team);
        var player=Bukkit.getPlayer(id);
        return player==null?"玩家 "+(team+1):Nicknames.name(player);
    }
}

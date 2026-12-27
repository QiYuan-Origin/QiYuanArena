package cn.qiyuan.arena;

import java.util.UUID;
import java.util.ArrayList;
import java.util.List;

final class PlateRules {
    private PlateRules(){}
    static boolean noPush(Room room,UUID player){
        return LegacyKits.active(room)&&PvpEngine.enrolled(room,player);
    }
    static boolean teamView(Room room,UUID viewer){
        return room!=null&&room.teamFight()&&room.state==Room.State.PLAYING
                &&!room.exited.contains(viewer)&&(room.members.containsKey(viewer)||room.spectators.contains(viewer));
    }
    static int visibleSide(Room room,UUID target){
        return room.exited.contains(target)||room.spectators.contains(target)?-1:room.members.getOrDefault(target,-1);
    }
    static net.kyori.adventure.text.Component tabName(net.kyori.adventure.text.Component original,String name,int side){
        var color=net.kyori.adventure.text.format.TextColor.color(Room.waypointColor(side).asRGB());
        if(original==null)return net.kyori.adventure.text.Component.text(name,color);
        // Preserve rank prefixes, decorations and suffixes supplied by other plugins.
        return original.replaceText(builder->builder.matchLiteral(name).replacement((match,text)->text.color(color))).colorIfAbsent(color);
    }
    static boolean enemy(Room room,UUID viewer,UUID target){
        if(room==null||room.state!=Room.State.PLAYING||room.preparing()||viewer.equals(target))return false;
        Integer a=room.members.get(viewer),b=room.members.get(target);
        return a!=null&&b!=null&&!a.equals(b)&&room.alive.contains(viewer)&&room.alive.contains(target)
                &&!room.exited.contains(viewer)&&!room.exited.contains(target)
                &&!room.spectators.contains(viewer)&&!room.spectators.contains(target);
    }
    static String elapsed(long seconds){
        long n=Math.max(0,seconds);
        return (n>=3600?n/3600+" 小时 ":"")+(n>=60?n/60%60+" 分 ":"")+n%60+" 秒";
    }
    static String frame(int ticks){return String.valueOf("◴◷◶◵".charAt(Math.floorMod(ticks/4,4)));}
    static int health(double value){return (int)Math.ceil(Math.max(0,value));}
    static String healthLine(int health){return health+" ♥";}
    record HealthParts(String value,String heart,String absorption){}
    static HealthParts healthParts(int health,int absorption){
        return new HealthParts(String.valueOf(health)," ♥",absorption>0?" +"+absorption:"");
    }
    static List<String> nameplateLines(String name,String status,int health,int absorption){
        var lines=new ArrayList<String>(3);
        if(status!=null&&!status.isEmpty())lines.add(status);
        lines.add(name);
        if(health>=0){var parts=healthParts(health,absorption);lines.add(parts.value()+parts.heart()+parts.absorption());}
        return List.copyOf(lines);
    }
}

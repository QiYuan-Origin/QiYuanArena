package cn.qiyuan.arena;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** A captain's immutable draft. A changed party cannot inherit stale button actions. */
record PartySplit(List<UUID> roster, Set<UUID> blue,boolean ffa) {
    PartySplit(List<UUID> roster,Set<UUID> blue){this(roster,blue,false);}
    PartySplit toggleFfa(){return new PartySplit(roster,blue,!ffa);}
    int teams(){return ffa?roster.size():2;}
    PartySplit {
        roster=List.copyOf(roster);
        blue=Set.copyOf(blue);
        if(roster.size()<2||roster.size()>8||new HashSet<>(roster).size()!=roster.size()||!roster.containsAll(blue))
            throw new IllegalArgumentException("队伍 PvP 需要 2 至 8 名不同的玩家。");
    }
    static PartySplit initial(List<UUID> roster){
        var blue=new HashSet<UUID>();
        for(int i=1;i<roster.size();i+=2)blue.add(roster.get(i));
        return new PartySplit(roster,blue);
    }
    PartySplit randomize(){
        if(ffa)return this;
        var shuffled=new ArrayList<>(roster);
        Collections.shuffle(shuffled);
        int size=(roster.size()+(ThreadLocalRandom.current().nextBoolean()?1:0))/2;
        var next=new HashSet<>(shuffled.subList(0,size));
        if(next.equals(blue)){next.remove(shuffled.getFirst());next.add(shuffled.get(size));}
        return new PartySplit(roster,next);
    }
    PartySplit move(UUID id){
        if(ffa)return this;
        if(!roster.contains(id))throw new IllegalArgumentException("队伍成员已变动，请重新分队。");
        var next=new HashSet<>(blue);
        if(!next.add(id))next.remove(id);
        return new PartySplit(roster,next);
    }
    int side(UUID id){return ffa?roster.indexOf(id):blue.contains(id)?1:0;}
    int size(int side){
        if(side<0||side>=teams())return 0;
        return ffa?1:side==1?blue.size():roster.size()-blue.size();
    }
    int largest(){return Math.max(size(0),size(1));}
    boolean ready(){return size(0)>0&&size(1)>0;}
    void validate(UUID captain,List<UUID> current,int limit){
        if(!roster.getFirst().equals(captain)||!roster.equals(current))
            throw new IllegalArgumentException("队长或成员已变动，请重新分队。");
        if(roster.size()>limit)throw new IllegalArgumentException("队伍人数超过服务器上限。");
        if(!ready())throw new IllegalArgumentException("红队和蓝队都需要至少一名玩家。");
    }
    boolean matches(Map<UUID,Integer> members){
        return roster.size()==members.size()&&roster.stream().allMatch(id->Objects.equals(members.get(id),side(id)));
    }
    double spawnOffset(UUID id){
        int team=side(id),index=0;
        for(UUID member:roster){
            if(member.equals(id))break;
            if(side(member)==team)index++;
        }
        return 2*index-(size(team)-1);
    }
}

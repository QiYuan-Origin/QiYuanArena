package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.World;

/** One identity per live Arena round. Delayed GameFun effects retain this identity. */
final class FlashRoom {
    private final Room arena;
    private final int generation;
    private final World world;
    private boolean ended;
    private final Map<UUID,Integer> contributions=new HashMap<>();
    private boolean doublePrey, triplePrey, dragon;
    private final Set<UUID> tripleVotes=new HashSet<>();
    FlashRoom(Room arena) {
        this.arena=arena;
        generation=arena.generation;
        world=arena.world;
    }
    void end(){ended=true;}
    String getRoomId(){return arena.id+":"+generation;}
    World getGameWorld(){return world;}
    FlashVariant getGameMode(){return FlashVariant.FLASH;}
    FlashDifficulty getFlashDifficulty(){return FlashDifficulty.NORMAL;}
    FlashRoomState getState(){return isGameActuallyStarted()?FlashRoomState.PLAYING:FlashRoomState.ENDED;}
    boolean isGameActuallyStarted(){
        return !ended && arena.generation==generation && arena.duel==Room.Duel.FLASH
                && arena.state==Room.State.PLAYING && !arena.preparing() && arena.world==world && world!=null;
    }
    boolean isSpectator(UUID id){return !isGameActuallyStarted() || !arena.alive.contains(id) || !arena.members.containsKey(id);}
    boolean isHunter(UUID id){return !isSpectator(id)&&arena.members.get(id)==0;}
    boolean isPrey(UUID id){return !isSpectator(id)&&arena.members.get(id)!=0;}
    boolean friendlyFire(){return arena.friendlyFire;}
    boolean allowsDamage(UUID source,UUID target){
        return !isSpectator(source)&&!isSpectator(target)&&!source.equals(target)
                && (friendlyFire()||!Objects.equals(arena.members.get(source),arena.members.get(target)));
    }
    Set<UUID> getAllPlayerUUIDs(){return isGameActuallyStarted()?arena.members.keySet():Set.of();}
    List<UUID> getPreyUUIDs(){return getAllPlayerUUIDs().stream().filter(this::isPrey).toList();}
    int getPlayerCount(){return getAllPlayerUUIDs().size();}
    void broadcast(String message){for(UUID id:getAllPlayerUUIDs()){var p=Bukkit.getPlayer(id);if(p!=null)p.sendMessage(message);}}
    void addSharedBackpackContribution(UUID id,int amount){contributions.merge(id,amount,Integer::sum);}
    UUID getActiveSwapPrey(){return getPreyUUIDs().stream().findFirst().orElse(null);}
    boolean isDoublePreyEnabled(){return doublePrey;}
    void setDoublePreyEnabled(boolean value){doublePrey=value;}
    boolean isFlashTriplePreyEnabled(){return triplePrey;}
    void setFlashTriplePreyEnabled(boolean value){triplePrey=value;}
    void clearFlashTriplePreyVotes(){tripleVotes.clear();}
    boolean isEndFlashDragonDefeated(){return dragon;}
    void setEndFlashDragonDefeated(boolean value){dragon=value;}
}

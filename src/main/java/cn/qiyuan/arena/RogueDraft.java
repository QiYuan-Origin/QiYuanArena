package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** One run per match. Only the hand is discarded at a round boundary. */
final class RogueDraft {
    final RogueCards cards;
    private final RogueCards.Pool pool;
    private final Map<UUID,RogueCards.Growth> builds=new HashMap<>();
    private final Map<UUID,List<RogueCards.Card>> offers=new HashMap<>();
    private final Map<UUID,RogueCards.Card> choices=new HashMap<>();
    private static final class Window { Runnable release=()->{}; }
    private final Map<UUID,Window> dialogs=new HashMap<>();
    private int epoch=-1, ticks, lastCount=-1;

    RogueDraft(RogueCards cards,RogueCards.Pool pool){
        this.cards=Objects.requireNonNull(cards);
        this.pool=Objects.requireNonNull(pool);
    }
    RogueCards.Growth growth(UUID id){return builds.computeIfAbsent(id,k->new RogueCards.Growth());}
    boolean choosing(){return epoch>=0;}
    List<RogueCards.Card> offer(UUID id){return offers.getOrDefault(id,List.of());}
    void begin(Room room){
        if(choosing()||room.state!=Room.State.RESETTING||room.rogue!=this)return;
        epoch=room.generation;
        ticks=20*cards.seconds();
        lastCount=-1;
        for(UUID id:room.members.keySet()){
            if(room.spectators.contains(id)||room.exited.contains(id))continue;
            var hand=cards.draw(growth(id),pool,round(room,id),ThreadLocalRandom.current());
            if(!hand.isEmpty())offers.put(id,hand);
        }
    }
    // Use the next roster, not room.alive: the previous round's casualties are playing again.
    RogueCards.Round round(Room room,UUID player){
        boolean teammate=false,fire=false;
        int enemies=0;
        Integer team=room.members.get(player);
        for(var entry:room.members.entrySet()){
            UUID id=entry.getKey();
            if(id.equals(player)||room.spectators.contains(id)||room.exited.contains(id))continue;
            if(entry.getValue().equals(team)){teammate=true;continue;}
            enemies++;
            var build=builds.get(id);
            if(build!=null&&build.canIgnite())fire=true;
        }
        return new RogueCards.Round(teammate,enemies,fire);
    }
    boolean choose(Room r,int generation,UUID id,RogueCards.Card card){
        if(!choosing()||r.rogue!=this||r.state!=Room.State.RESETTING||r.generation!=epoch||epoch!=generation
                ||!r.members.containsKey(id)||r.spectators.contains(id)||r.exited.contains(id)||choices.containsKey(id)
                ||offer(id).stream().noneMatch(candidate->candidate==card))return false;
        cards.apply(growth(id),card);
        choices.put(id,card);
        return true;
    }
    void depart(UUID id){
        offers.remove(id);
        builds.remove(id);
        choices.remove(id);
        closeDialog(id);
    }
    void cancel(){
        closeHand();
    }
    private void closeHand(){
        epoch=-1;
        offers.clear();
        choices.clear();
        for(UUID id:List.copyOf(dialogs.keySet()))closeDialog(id);
    }
    boolean resolve(Room room,boolean expired){
        return resolve(room,expired,(id,card)->{});
    }
    boolean resolve(Room room,boolean expired,BiConsumer<UUID,RogueCards.Card> reveal){
        if(!choosing()||room.generation!=epoch||room.rogue!=this||room.state!=Room.State.RESETTING)return false;
        for(UUID id:List.copyOf(offers.keySet())){
            if(!room.members.containsKey(id)||room.spectators.contains(id)||room.exited.contains(id)){depart(id);continue;}
            if(choices.containsKey(id))continue;
            if(!expired)return false;
            var hand=offer(id);
            choose(room,epoch,id,hand.get(ThreadLocalRandom.current().nextInt(hand.size())));
        }
        // Lock the entire hand before revealing any pick. Use roster order for every viewer.
        for(UUID id:room.members.keySet()){
            var card=choices.get(id);
            if(card!=null)reveal.accept(id,card);
        }
        closeHand();
        return true;
    }
    // Called by Games' main-thread lifecycle tick. No detached timers or stale re-open tasks.
    boolean advance(ArenaPlugin plugin,Room room){
        if(!choosing()||room.generation!=epoch||room.rogue!=this||room.state!=Room.State.RESETTING)return false;
        if(resolve(room,ticks<=0,(id,card)->plugin.games.broadcast(room,"rogue-chosen",
                Map.of("player",Objects.toString(Nicknames.name(id),id.toString()),"card",card.name()))))return true;
        if(!choosing()||room.generation!=epoch)return false;
        int seconds=(ticks+19)/20;
        boolean refresh=ticks%20==0||lastCount!=choices.size();
        lastCount=choices.size();
        ticks--;
        for(UUID id:List.copyOf(offers.keySet())){
            Player p=Bukkit.getPlayer(id);
            if(p==null||!p.isOnline()||plugin.games.room(id)!=room)continue;
            if(p.isDead()||p.getWorld()!=room.world)continue;
            if(!choices.containsKey(id)&&!dialogs.containsKey(id))open(plugin,room,p,seconds);
            if(refresh){
                var selected=choices.get(id);
                var values=Map.of("seconds",seconds,"card",selected==null?"":selected.name(),
                        "total",offers.size(),"chosen",choices.size());
                String key=selected==null?"rogue-draw.countdown":"rogue-draw.waiting";
                String label=plugin.files.menus.getString(key,"");
                if(selected!=null)label+="  "+plugin.files.menus.getString("rogue-draw.progress","");
                p.sendActionBar(plugin.text.parse(plugin.text.fill(label,values)));
            }
        }
        return false;
    }
    private void closeDialog(UUID id){
        Window window=dialogs.remove(id);
        if(window==null)return;
        window.release.run();
        Player p=Bukkit.getPlayer(id);
        if(p!=null&&p.isOnline())p.closeDialog();
    }
    private void open(ArenaPlugin plugin,Room room,Player player,int seconds){
        UUID id=player.getUniqueId();
        int generation=epoch;
        var hand=offer(id);
        var window=new Window();
        dialogs.put(id,window);
        window.release=RogueDraftDialog.show(plugin,player,hand,room.round,seconds,index->{
            if(!dialogs.remove(id,window)||index<0||index>=hand.size()||plugin.games.room(id)!=room
                    ||!plugin.games.currentRound(room,generation)
                    ||player.getWorld()!=room.world||!player.isOnline())return;
            choose(room,generation,id,hand.get(index));
        },()->dialogs.remove(id,window));
    }
}

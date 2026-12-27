package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Observe only completed player transactions. Never copy combat stacks into a saved kit. */
final class SlotMemory {
    private final ArenaPlugin plugin;
    private final Map<UUID,Session> sessions=new HashMap<>();
    private record PendingDraft(RogueLayout layout,int generation) {}
    private final Map<UUID,PendingDraft> pendingDrafts=new HashMap<>();
    static final class Session {
        final RoundReady opening;
        final Room room;
        final int round,generation;
        final String kit;
        final ItemStack[] template;
        int[] order;
        ItemStack[] before;
        boolean scheduled,finishing;
        Session(Room room,String kit,ItemStack[] template,int[] order){
            this.room=room;this.opening=room.preparation;this.round=room.round;this.generation=room.generation;
            this.kit=kit;this.template=template;this.order=order;
        }
        boolean accepts(Room current,UUID id){
            return current==room && opening!=null && room.state==Room.State.PLAYING
                    && (room.preparation==opening || finishing&&room.preparation==null&&before!=null)
                    && room.round==round && room.generation==generation && !room.settling && room.alive.contains(id)
                    && room.members.containsKey(id) && !room.spectators.contains(id) && !room.exited.contains(id);
        }
    }
    SlotMemory(ArenaPlugin plugin){this.plugin=plugin;}
    // A hand can acquire new items every round. It is never a stable layout template.
    static boolean recordable(Room room,String key){
        return !key.isEmpty()&&!Loadouts.ROGUE.equals(key)&&!Loadouts.ROGUE.equals(room.matchKey)&&room.rogue==null;
    }
    void start(Player p,Room r,String key,ItemStack[] template){
        stop(p);
        // Score-mode respawns also issue equipment, but must never reopen layout recording.
        if(r.preparing()&&!r.settling&&recordable(r,key))
            sessions.put(p.getUniqueId(),new Session(r,key,template,plugin.loadouts.read(p,key,template)));
    }
    void stop(Player p){
        sessions.remove(p.getUniqueId());
        pendingDrafts.remove(p.getUniqueId());
    }

    ItemStack[] startRogue(Player player,Room room,ItemStack[] items){
        stop(player);
        return room.rogue.growth(player.getUniqueId()).layout.arrange(items);
    }
    static boolean draftFighter(Room room,UUID id){
        return room!=null && room.rogue!=null && room.state==Room.State.PLAYING && !room.rogue.choosing()
                && room.alive.contains(id) && room.members.containsKey(id)
                && !room.spectators.contains(id) && !room.exited.contains(id);
    }
    static ItemStack[] snapshot(Player player){
        var held=Arrays.copyOf(player.getInventory().getContents(),42);
        held[41]=player.getItemOnCursor();
        return Games.cloneItems(held);
    }
    // Death snapshots are taken before vanilla clears the inventory and applied only if the
    // death was accepted. Survivors commit the same information once, before changing worlds.
    void captureRogue(Room room,UUID id,ItemStack[] contents){
        if(contents==null||!draftFighter(room,id))return;
        var build=room.rogue.growth(id);
        pendingDrafts.remove(id,new PendingDraft(build.layout,room.generation));
        build.layout.remember(contents);
        room.rogue.cards.capture(build,contents);
    }
    private void observeRogue(Player player,Room room,UUID id){
        if(!draftFighter(room,id))return;
        var layout=room.rogue.growth(id).layout;
        var pending=new PendingDraft(layout,room.generation);
        if(pending.equals(pendingDrafts.get(id)))return;
        pendingDrafts.put(id,pending);
        Bukkit.getScheduler().runTask(plugin,()->{
            if(pendingDrafts.get(id)!=pending)return;
            pendingDrafts.remove(id);
            if(!player.isOnline()||player.isDead()
                    ||plugin.games.room(player)!=room||room.generation!=pending.generation()||!draftFighter(room,id)
                    ||!player.getItemOnCursor().isEmpty())return;
            layout.remember(player.getInventory().getContents());
        });
    }
    // A final swap can still be waiting for its next-tick callback when everyone
    // readies up. Flush only completed transactions, before any combat items change.
    void finishPreparation(Room room){
        for(UUID id:room.members.keySet()){
            Session s=sessions.get(id);
            if(s==null||s.room!=room)continue;
            Player player=Bukkit.getPlayer(id);
            if(player==null||!player.isOnline()||!s.accepts(plugin.games.room(player),id)){
                sessions.remove(id,s);
                continue;
            }
            if(player.getItemOnCursor().isEmpty()){
                sessions.remove(id,s);
                commit(player,s);
                // Final comparison catches unobserved swaps and a close in the same tick.
                reconcile(player,s);
            }else{
                // The player picked up a stack during the countdown. Only finish that
                // transaction, never start another one after combat has begun.
                if(s.before==null)s.before=issued(s);
                s.finishing=true;
                Bukkit.getScheduler().runTaskLater(plugin,()->sessions.remove(id,s),40L);
            }
        }
    }
    // Match unchanged slots first, including identical stacks. Split, merged or lost items
    // are not permutations and cannot be learned. Empty destinations keep a source index.
    static <T> int[] reorder(int[] previous,T[] before,T[] after){
        if(previous.length!=before.length||previous.length!=after.length)return null;
        int[] next=previous.clone();
        boolean[] used=new boolean[next.length];
        for(int i=0;i<next.length;i++)used[i]=Objects.equals(before[i],after[i]);
        for(int i=0;i<next.length;i++){
            if(Objects.equals(before[i],after[i]))continue;
            int src=0;
            while(src<next.length&&(used[src]||!Objects.equals(before[src],after[i])))src++;
            if(src==next.length)return null;
            used[src]=true;next[i]=previous[src];
        }
        return next;
    }
    void observe(Player p){
        UUID id=p.getUniqueId();
        Session s=sessions.get(id);
        Room room=plugin.games.room(p);
        if(s==null){observeRogue(p,room,id);return;}
        if(!s.accepts(room,id))return;
        if(p.getItemOnCursor().isEmpty()){
            commit(p,s);
            if(s.finishing)return;
            s.before=Games.cloneItems(p.getInventory().getContents());
        }
        if(s.scheduled)return;
        s.scheduled=true;
        Bukkit.getScheduler().runTask(plugin,()->{
            s.scheduled=false;
            if(p.isOnline()&&sessions.get(p.getUniqueId())==s&&p.getItemOnCursor().isEmpty())commit(p,s);
        });
    }
    private static ItemStack[] issued(Session s){
        ItemStack[] issued=new ItemStack[s.order.length];
        for(int i=0;i<issued.length;i++)issued[i]=s.template[s.order[i]];
        return issued;
    }
    private void reconcile(Player player,Session s){
        s.before=issued(s);
        commit(player,s);
    }
    // CraftItemStack wraps a mutable server stack. Compare immutable slot values,
    // and normalise the two ways Paper represents empty inventory slots.
    record StackKey(Material material,int count,String potion,Map<org.bukkit.enchantments.Enchantment,Integer> enchantments) {}
    private static StackKey[] keys(ItemStack[] items){
        return Arrays.stream(items,0,41).map(item->{
            if(item==null||item.isEmpty())return null;
            var potion=item.getData(io.papermc.paper.datacomponent.DataComponentTypes.POTION_CONTENTS);
            return new StackKey(item.getType(),item.getAmount(),potion==null?"":String.valueOf(potion.potion()),item.getEnchantments());
        }).toArray(StackKey[]::new);
    }
    private void commit(Player p,Session s){
        ItemStack[] before=s.before;
        if(before==null||!s.accepts(plugin.games.room(p),p.getUniqueId()))return;
        s.before=null;
        if(s.finishing)sessions.remove(p.getUniqueId(),s);
        var current=p.getInventory().getContents();
        int[] next=reorder(s.order,keys(before),keys(current));
        if(next==null||Arrays.equals(s.order,next)||!Loadouts.valid(next,s.template))return;
        for(int i=0;i<next.length;i++){
            if(s.order[i]==next[i])continue;
            ItemStack expected=s.template[next[i]],actual=current[i];
            // A picked-up or consumed item must not move another starting stack.
            if((expected==null||expected.isEmpty())?(actual!=null&&!actual.isEmpty()):
                    actual==null||expected.getType()!=actual.getType())return;
        }
        plugin.loadouts.storeOrder(p,s.kit,next);
        s.order=next;
    }
}

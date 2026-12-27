package cn.qiyuan.arena;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** A private client-side view of the camera target. Never install a target stack in the viewer's inventory. */
final class SpectatorMirror {
    private static final String GUARD="arena_spectator_inventory";
    private final ServerPlayer viewer;
    private final Room room;
    private final int generation;
    private final Channel channel;
    private final Guard guard=new Guard();
    private final ItemStack[] slots=new ItemStack[46];
    private UUID target;
    private int selected=-1,state=-1;

    private SpectatorMirror(ServerPlayer viewer,Room room,Channel channel){
        this.viewer=viewer;this.room=room;this.generation=room.generation;this.channel=channel;
        Arrays.fill(slots,ItemStack.EMPTY);
    }
    static SpectatorMirror attach(ServerPlayer viewer,Room room){
        Channel channel=viewer.connection.connection.channel;
        if(channel==null||!channel.isActive())return null;
        var pipeline=channel.pipeline();
        if(pipeline.get("packet_handler")==null||pipeline.get(GUARD)!=null)return null;
        var mirror=new SpectatorMirror(viewer,room,channel);
        // Netty orders handler installation before the following writes to this channel.
        pipeline.addBefore("packet_handler",GUARD,mirror.guard);
        return mirror;
    }
    boolean current(ServerPlayer player,Room match){
        return viewer==player&&room==match&&generation==match.generation&&channel.isActive()
                &&player.connection.connection.channel==channel&&channel.pipeline().get(GUARD)==guard;
    }
    boolean follows(UUID id){return id.equals(target);}
    void refresh(){guard.refresh.set(true);}

    void update(ServerPlayer fighter){
        var inventory=fighter.getInventory();
        var menu=viewer.inventoryMenu;
        boolean full=guard.refresh.getAndSet(false)||!follows(fighter.getUUID())||state!=menu.getStateId();
        target=fighter.getUUID();
        state=menu.getStateId();
        for(int i=0;i<=40;i++){
            int slot=SpectatorInventory.nativeSlot(i);
            var item=inventory.getItem(i);
            if(!ItemStack.matches(slots[slot],item)){
                slots[slot]=item.copy();
                if(!full)viewer.connection.send(new ClientboundContainerSetSlotPacket(0,state,slot,slots[slot]));
            }
        }
        if(full)viewer.connection.send(new ClientboundContainerSetContentPacket(0,state,List.copyOf(Arrays.asList(slots)),ItemStack.EMPTY));
        if(full||selected!=inventory.getSelectedSlot()){
            selected=inventory.getSelectedSlot();
            viewer.connection.send(new ClientboundSetHeldSlotPacket(selected));
        }
    }
    void close(){
        guard.enabled=false;
        if(channel.pipeline().get(GUARD)==guard)channel.pipeline().remove(guard);
        if(!channel.isActive()||viewer.connection.connection.channel!=channel)return;
        var menu=viewer.inventoryMenu;
        // Always use the viewer's current contents. Arena may already have restored the pre-match inventory.
        viewer.connection.send(new ClientboundContainerSetContentPacket(0,menu.getStateId(),
                menu.getItems().stream().map(ItemStack::copy).toList(),menu.getCarried().copy()));
        viewer.connection.send(new ClientboundSetHeldSlotPacket(viewer.getInventory().getSelectedSlot()));
    }
    /** No Bukkit or world reads on the network thread. Only mirrored inventory actions are intercepted. */
    private static final class Guard extends ChannelInboundHandlerAdapter {
        private volatile boolean enabled=true;
        private final AtomicBoolean refresh=new AtomicBoolean();
        @Override public void channelRead(ChannelHandlerContext context,Object message)throws Exception{
            if(enabled){
                // The client echoes a server-selected hotbar slot from MultiPlayerGameMode.tick().
                if(message instanceof ServerboundSetCarriedItemPacket)return;
                if(message instanceof ServerboundContainerClickPacket click&&click.containerId()==0
                        ||message instanceof ServerboundPlaceRecipePacket recipe&&recipe.containerId()==0
                        ||message instanceof ServerboundContainerButtonClickPacket button&&button.containerId()==0
                        ||message instanceof ServerboundContainerSlotStateChangedPacket change&&change.containerId()==0
                        ||message instanceof ServerboundSelectBundleItemPacket
                        ||message instanceof ServerboundSetCreativeModeSlotPacket
                        ||message instanceof ServerboundPlayerActionPacket action&&switch(action.getAction()){
                            case DROP_ITEM,DROP_ALL_ITEMS,SWAP_ITEM_WITH_OFFHAND -> true;
                            default -> false;
                        }){
                    refresh.set(true);
                    return;
                }
                if(message instanceof ServerboundContainerClosePacket close&&close.getContainerId()==0)refresh.set(true);
            }
            super.channelRead(context,message);
        }
    }
}

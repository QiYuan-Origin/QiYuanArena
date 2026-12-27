package cn.qiyuan.arena;

import ca.spottedleaf.moonrise.patches.entity_tracker.EntityTrackerEntity;
import net.minecraft.server.level.ChunkMap;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import java.util.ArrayList;
import java.util.HashMap;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import org.bukkit.craftbukkit.entity.CraftAbstractArrow;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.world.phys.Vec3;

/** Close-range arrows can spawn and disappear in a single client render interval.
 * Pace the first frames of very short flights and defer visual removal only on confirmed hits. */
final class ArrowVisuals {
    static final class Timing {
        static final long VISIBLE_NANOS = TimeUnit.MILLISECONDS.toNanos(120);
        static double pace(double ticks) {
            return ticks > 0 && ticks <= 2.15 ? Math.max(0.06, ticks / 4.0) : 1.0;
        }
        static boolean missedStart(long start, long gapStart, long gapEnd) {
            // A tick can finish just after the packet went out but before the client processed it.
            return gapEnd > start && gapStart - start <= TimeUnit.MILLISECONDS.toNanos(90)
                    && gapEnd - gapStart >= TimeUnit.MILLISECONDS.toNanos(125);
        }
        static long remaining(long elapsed) {
            return elapsed >= 0 && elapsed < VISIBLE_NANOS ? VISIBLE_NANOS - elapsed : 0;
        }
    }
    private static final long TRACK_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
    private static final class Shot {
        final long fired = System.nanoTime();
        final double pace;
        final boolean advance;
        volatile Vec3 contact;
        volatile boolean restored;
        volatile ClientboundBundlePacket bouncePacket;
        volatile ClientboundBundlePacket currentPacket;
        volatile boolean recovering;
        volatile boolean grounded;
        Shot(double pace, boolean advance) { this.pace = pace; this.advance=advance; }
    }
    private final Map<UUID, Shot> shots = new ConcurrentHashMap<>();
    // Only the main thread touches Bukkit entities. Correct a prediction if the target dodges,
    // a block intercepts the shot, or a shield reflects it.
    private final Map<CraftAbstractArrow, Shot> corrections = new HashMap<>();

    void launch(CraftAbstractArrow arrow, double ticks) {
        Shot shot = new Shot(Timing.pace(Math.abs(ticks)),ticks>0);
        shots.put(arrow.getUniqueId(), shot);
        if (shot.pace < 1) corrections.put(arrow, shot);
    }
    void contact(UUID id, Vec3 point) {
        Shot shot = shots.get(id);
        if (shot != null) shot.contact = point;
    }
    // An arrow that bounced off a shield can have been deleted by client prediction.
    // Wait for the damage callback to finish before reading its real outgoing velocity.
    private record Rebound(Vec3 incoming,int age) { }
    private final Map<CraftAbstractArrow,Rebound> rebounds = new HashMap<>();
    private final Map<CraftAbstractArrow,Shot> settling=new HashMap<>();
    void blocked(CraftAbstractArrow arrow) {
        rebounds.put(arrow,new Rebound(arrow.getHandle().getDeltaMovement(),arrow.getHandle().tickCount));
        corrections.remove(arrow);
        Shot shot=shots.get(arrow.getUniqueId());
        if (shot!=null) shot.restored=true;
    }
    private void rebound(CraftAbstractArrow arrow,Vec3 incoming,Vec3 pos) {
        var handle=arrow.getHandle();
        if (!arrow.isValid() || handle.isRemoved() || handle.isInGround() || handle.isNoPhysics()) return;
        Vec3 velocity=handle.getDeltaMovement();
        if (velocity.dot(incoming)>=0 || velocity.lengthSqr()<1e-8) return;
        var bundle=pairAt(arrow,pos);
        Shot shot=shots.get(arrow.getUniqueId());
        if(shot!=null){
            shot.bouncePacket=bundle;
            settling.put(arrow,shot);
        }
        for(var viewer:arrow.getTrackedBy()) ((CraftPlayer)viewer).getHandle().connection.send(bundle);
    }
    private static ClientboundBundlePacket pairAt(CraftAbstractArrow arrow,Vec3 pos) {
        var handle=arrow.getHandle();
        Vec3 velocity=handle.getDeltaMovement();
        int id=handle.getId();
        var owner=handle.getOwner();
        var pair=new ClientboundAddEntityPacket(id,handle.getUUID(),pos.x,pos.y,pos.z,
                handle.getXRot(),handle.getYRot(),handle.getType(),owner==null?0:owner.getId(),
                velocity,handle.getYHeadRot());
        var data=handle.getEntityData().getNonDefaultValues();
        var reset=new ClientboundRemoveEntitiesPacket(id);
        return new ClientboundBundlePacket(data==null||data.isEmpty()?List.of(reset,pair):
                List.of(reset,pair,new ClientboundSetEntityDataPacket(id,data)));
    }
    // Pair only after the tracker has advanced its relative movement baseline.
    // Otherwise the pre-impact delta is applied again on top of the absolute spawn.
    void finishTick() {
        if(!settling.isEmpty())settling.entrySet().removeIf(entry->{
            var arrow=entry.getKey();
            var shot=entry.getValue();
            if(!arrow.isValid()||arrow.getHandle().isRemoved()||System.nanoTime()-shot.fired>2_000_000_000L)return true;
            if(shot.recovering){
                shot.currentPacket=pairAt(arrow,arrow.getHandle().position());
                shot.grounded=arrow.getHandle().isInGround();
            }
            return false;
        });
        if(rebounds.isEmpty())return;
        rebounds.entrySet().removeIf(entry->{
            var arrow=entry.getKey();
            var handle=arrow.getHandle();
            var bounce=entry.getValue();
            if(!arrow.isValid()||handle.isRemoved()||handle.isInGround()||handle.tickCount-bounce.age()>8)return true;
            if(handle.tickCount<=bounce.age())return false;
            ChunkMap.TrackedEntity tracked=((EntityTrackerEntity)handle).moonrise$getTrackedEntity();
            if(tracked==null)return true;
            // The tracker can trail the simulated arrow by a tick. The next relative
            // packet is based on this exact position, not the current physics position.
            Vec3 base=tracked.serverEntity.getPositionBase();
            if(base.distanceToSqr(handle.position())>1.0 && handle.tickCount-bounce.age()<3)return false;
            rebound(arrow,bounce.incoming(),base.distanceToSqr(handle.position())<=1.0?base:handle.position());
            return true;
        });
    }
    void expire() {
        corrections.entrySet().removeIf(entry -> {
            CraftAbstractArrow arrow = entry.getKey();
            var handle = arrow.getHandle();
            Shot shot = entry.getValue();
            if (handle.isRemoved()) return true;
            if (handle.tickCount < 2 && !handle.isInGround() && shot.contact == null
                    && System.nanoTime() - shot.fired < TRACK_NANOS) return false;
            shot.restored = true;
            if (arrow.isValid()) {
                var position = ClientboundEntityPositionSyncPacket.of(handle);
                var motion = new ClientboundSetEntityMotionPacket(handle);
                for (var player : arrow.getTrackedBy()) {
                    var connection = ((CraftPlayer) player).getHandle().connection;
                    connection.send(position);
                    connection.send(motion);
                }
            }
            return true;
        });
        if (shots.isEmpty()) return;
        long now = System.nanoTime();
        shots.values().removeIf(shot -> now - shot.fired >= TRACK_NANOS);
    }
    void clear() { settling.clear(); rebounds.clear(); corrections.clear(); shots.clear(); }

    private static final class Seen {
        final Shot shot;
        final long time;
        final ClientboundAddEntityPacket add;
        ClientboundSetEntityDataPacket metadata;
        boolean missed;
        long recovery;

        Seen(Shot shot, long time, ClientboundAddEntityPacket add) {
            this.shot = shot;
            this.time = time;
            this.add = add;
        }
    }

    /** One instance per channel, all access on that channel's event loop. */
    final class View {
        private final Map<Integer, Seen> seen = new HashMap<>();
        private final Map<Integer, Seen> pending = new HashMap<>();
        private final Map<Integer, Seen> bouncing = new HashMap<>();

        private final int viewerId;
        View(int viewerId) { this.viewerId = viewerId; }
        private long lastTick;
        private long clientTicks;
        private void recordGap(Seen v, long now) {
            if (Timing.missedStart(v.time, lastTick, now) || v.missed) {
                v.missed = true;
                v.recovery = now;
            }
        }
        void clientTick() {
            long now = System.nanoTime();
            if (lastTick != 0 && now - lastTick >= TimeUnit.MILLISECONDS.toNanos(125)) {
                for (Seen v : seen.values()) recordGap(v, now);
                for (Seen v : pending.values()) recordGap(v, now);
                for (Seen v : bouncing.values()) recordGap(v, now);
            }
            lastTick = now;
            clientTicks++;
        }

        private ClientboundAddEntityPacket spawn(ClientboundAddEntityPacket add) {
            int id = add.getId();
            // Re-pairing (including id reuse) invalidates any queued removal.
            pending.remove(id);
            bouncing.remove(id);
            seen.remove(id);
            Shot shot = shots.get(add.getUUID());
            if (shot == null || shot.restored) return add;
            long now = System.nanoTime();
            seen.values().removeIf(v -> now - v.time >= TRACK_NANOS);
            seen.put(id, new Seen(shot, now, add));
            if (shot.pace == 1) return add;
            Vec3 step = add.getMovement().scale(shot.pace);
            // Keep the shooter's own critical trail out of the near camera plane.
            // Subtract the same distance from the remaining visual path.
            double advance = shot.advance && add.getData() == viewerId ? Math.min(1.05, step.length() * 1.65) : 0;
            Vec3 offset = step.normalize().scale(advance);
            return new ClientboundAddEntityPacket(id, add.getUUID(), add.getX() + offset.x,
                    add.getY() + offset.y, add.getZ() + offset.z, add.getXRot(), add.getYRot(),
                    add.getType(), add.getData(), step.subtract(offset.scale(0.25)), add.getYHeadRot());
        }

        private Object observe(Object packet) {
            if (packet instanceof ClientboundAddEntityPacket add) return spawn(add);
            if (seen.isEmpty()) return packet;
            if (packet instanceof ClientboundSetEntityDataPacket data) {
                Seen v = seen.get(data.id());
                if (v != null && v.metadata == null) v.metadata = data;
            } else if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
                Seen v = seen.get(sync.id());
                if (v != null && !v.shot.restored && !sync.onGround()
                        && Timing.remaining(System.nanoTime() - v.time) > 0
                        && sync.values().position().distanceToSqr(v.add.getX(),v.add.getY(),v.add.getZ()) < 1e-8
                        && sync.values().deltaMovement().distanceToSqr(v.add.getMovement()) < 1e-6) {
                    // Tracker's redundant launch-position sync would snap the moving arrow back to the bow.
                    return null;
                }
            } else if (packet instanceof ClientboundSetEntityMotionPacket motion) {
                Seen v = seen.get(motion.getId());
                if (v != null && !v.shot.restored && v.shot.pace < 1
                        && motion.getMovement().distanceToSqr(v.add.getMovement()) < 1e-6) return null;
            }
            return packet;
        }

        // A stall can consume the whole bounce while the client catches up. Replay the
        // short visual segment only for that channel, then restore the live arrow.
        private void recoverBounce(ChannelHandlerContext ctx,int id,Seen v) {
            if(bouncing.get(id)!=v)return;
            long now=System.nanoTime();
            if(!ctx.channel().isActive() || now-v.time>1_150_000_000L){
                bouncing.remove(id,v);
                return;
            }
            if(lastTick!=0 && now-lastTick>110_000_000L || v.missed && v.recovery!=0 && now-v.recovery<90_000_000L){
                ctx.executor().schedule(()->recoverBounce(ctx,id,v),25,TimeUnit.MILLISECONDS);
                return;
            }
            if(!v.missed || v.recovery==0 || v.shot.contact==null){
                bouncing.remove(id,v);
                return;
            }
            Vec3 hit=v.shot.contact;
            Vec3 path=hit.subtract(v.add.getX(),v.add.getY(),v.add.getZ());
            if(!(path.length()>.1 && path.length()<16)){
                bouncing.remove(id,v);
                return;
            }
            v.shot.recovering=true;
            // Do not race the final in-ground metadata/position sent by the tracker.
            // A stalled viewer needs the two short legs in order, followed by rest.
            if(!v.shot.grounded && now-v.time<850_000_000L){
                ctx.executor().schedule(()->recoverBounce(ctx,id,v),35,TimeUnit.MILLISECONDS);
                return;
            }
            ctx.executor().schedule(()->playBounce(ctx,id,v,path,hit),80,TimeUnit.MILLISECONDS);
        }
        private void playBounce(ChannelHandlerContext ctx,int id,Seen v,Vec3 path,Vec3 hit){
            if(bouncing.get(id)!=v||!ctx.channel().isActive())return;
            replayTail(ctx,v,path,path.length(),hit);
            ctx.executor().schedule(()->{
                if(bouncing.get(id)==v && ctx.channel().isActive())ctx.writeAndFlush(v.shot.bouncePacket);
            },140,TimeUnit.MILLISECONDS);
            ctx.executor().schedule(()->{
                if(bouncing.remove(id,v) && ctx.channel().isActive() && v.shot.currentPacket!=null)
                    ctx.writeAndFlush(v.shot.currentPacket);
            },475,TimeUnit.MILLISECONDS);
        }

        boolean write(ChannelHandlerContext ctx, Object packet, ChannelPromise promise) {
            if (packet instanceof ClientboundBundlePacket bundle) {
                List<Packet<? super ClientGamePacketListener>> changed = null;
                int index = 0;
                for (var child : bundle.subPackets()) {
                    if(child instanceof ClientboundAddEntityPacket add){
                        Seen prior=seen.get(add.getId());
                        if(prior!=null && prior.shot.bouncePacket==bundle && prior.add.getUUID().equals(add.getUUID())){
                            int id=add.getId();
                            seen.remove(id);
                            bouncing.put(id,prior);
                            ctx.executor().schedule(()->recoverBounce(ctx,id,prior),150,TimeUnit.MILLISECONDS);
                            return false;
                        }
                    }
                    Object replacement = observe(child);
                    if (replacement != child && changed == null) {
                        changed = new ArrayList<>();
                        for (var prior : bundle.subPackets()) {
                            if (changed.size() == index) break;
                            changed.add(prior);
                        }
                    }
                    if (changed != null && replacement != null)
                        changed.add(replacement instanceof ClientboundAddEntityPacket add ? add : child);
                    index++;
                }
                if (changed == null) return false;
                if (changed.isEmpty()) promise.trySuccess();
                else ctx.write(new ClientboundBundlePacket(changed), promise);
                return true;
            }
            Object replacement = observe(packet);
            if (replacement != packet) {
                if (replacement == null) promise.trySuccess();
                else ctx.write(replacement, promise);
                return true;
            }
            if (packet instanceof ClientboundRespawnPacket) clear(ctx);
            else if (packet instanceof ClientboundRemoveEntitiesPacket remove && (!seen.isEmpty() || !pending.isEmpty() || !bouncing.isEmpty())) {
                var ids = remove.getEntityIds();
                int[] kept = null;
                int count = 0;
                for (int i = 0; i < ids.size(); i++) {
                    int id = ids.getInt(i);
                    bouncing.remove(id);
                    Seen v = seen.remove(id);
                    if (pending.containsKey(id) || v != null && hold(ctx, id, v)) {
                        if (kept == null) {
                            kept = new int[ids.size()];
                            for (int j = 0; j < i; j++) kept[count++] = ids.getInt(j);
                        }
                    } else if (kept != null) kept[count++] = id;
                }
                if (kept == null) return false;
                if (count == 0) promise.trySuccess();
                else ctx.write(new ClientboundRemoveEntitiesPacket(java.util.Arrays.copyOf(kept, count)), promise);
                return true;
            }
            return false;
        }

        private boolean hold(ChannelHandlerContext ctx, int id, Seen v) {
            long age = System.nanoTime() - v.time;
            long delay = Timing.remaining(age);
            if (lastTick != 0 && Timing.missedStart(v.time, lastTick, v.time + age)) v.missed = true;
            boolean stalled = age < TRACK_NANOS && v.missed;
            Vec3 hit = v.shot.contact;
            if ((delay == 0 && !stalled) || hit == null || v.shot.restored) return false;
            var add = v.add;
            Vec3 start = new Vec3(add.getX(), add.getY(), add.getZ());
            Vec3 path = hit.subtract(start);
            double length = path.length();
            if (!(length > 0.1 && length < 16)) return false;
            pending.put(id, v);
            // Give an already paced arrow time to fly. Re-pair only for unpredicted short hits
            // (the client may have discarded it), or after a client stall swallowed the whole flight.
            if (v.shot.pace == 1 && delay > 0 && !stalled) replayTail(ctx, v, path, length, hit);
            long wait = Math.max(delay + TimeUnit.MILLISECONDS.toNanos(25), TimeUnit.MILLISECONDS.toNanos(75));
            ctx.executor().schedule(() -> finish(ctx, id, v, path, length, hit), wait, TimeUnit.NANOSECONDS);
            return true;
        }

        private void finish(ChannelHandlerContext ctx, int id, Seen v, Vec3 path, double length, Vec3 hit) {
            if (pending.get(id) != v) return;
            long now = System.nanoTime();
            if (lastTick != 0 && Timing.missedStart(v.time, lastTick, now)) v.missed = true;
            if (lastTick != 0 && now - lastTick > TimeUnit.MILLISECONDS.toNanos(110)
                    && now - v.time < TimeUnit.MILLISECONDS.toNanos(750)) {
                ctx.executor().schedule(() -> finish(ctx, id, v, path, length, hit), 25, TimeUnit.MILLISECONDS);
                return;
            }
            // A stalled client catches up several simulation ticks before drawing a frame.
            // Wait past that burst, and only replay if the recorded gap covered this launch.
            if (v.missed && v.recovery != 0 && ctx.channel().isActive()) {
                long settle = Math.max(0, TimeUnit.MILLISECONDS.toNanos(90) - (now - v.recovery));
                ctx.executor().schedule(() -> {
                    if (pending.get(id) != v || !ctx.channel().isActive()) return;
                    replayTail(ctx, v, path, length, hit);
                    long firstTick = clientTicks;
                    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(300);
                    ctx.executor().schedule(() -> finishReplay(ctx,id,v,firstTick,deadline), 145, TimeUnit.MILLISECONDS);
                }, settle, TimeUnit.NANOSECONDS);
            } else remove(ctx, id, v);
        }

        private void finishReplay(ChannelHandlerContext ctx, int id, Seen v, long firstTick, long deadline) {
            if (pending.get(id) != v) return;
            if (clientTicks - firstTick < 3 && System.nanoTime() < deadline && ctx.channel().isActive()) {
                ctx.executor().schedule(() -> finishReplay(ctx,id,v,firstTick,deadline), 25, TimeUnit.MILLISECONDS);
            } else remove(ctx, id, v);
        }

        private void remove(ChannelHandlerContext ctx, int id, Seen v) {
            if (pending.remove(id, v) && ctx.channel().isActive())
                ctx.writeAndFlush(new ClientboundRemoveEntitiesPacket(id));
        }

        private void replayTail(ChannelHandlerContext ctx, Seen v, Vec3 path, double length, Vec3 hit) {
            var add = v.add;
            Vec3 tail = path.scale(Math.min(1.25 / length, 0.55));
            Vec3 from = hit.subtract(tail);
            var pair = new ClientboundAddEntityPacket(add.getId(), add.getUUID(), from.x, from.y, from.z,
                    add.getXRot(), add.getYRot(), add.getType(), add.getData(), tail.scale(0.23), add.getYHeadRot());
            var reset = new ClientboundRemoveEntitiesPacket(add.getId());
            ctx.writeAndFlush(new ClientboundBundlePacket(v.metadata == null
                    ? List.of(reset, pair) : List.of(reset, pair, v.metadata)));
        }

        void clear(ChannelHandlerContext ctx) {
            seen.clear();
            bouncing.clear();
            if (!pending.isEmpty() && ctx.channel().isActive()) {
                int[] ids = pending.keySet().stream().mapToInt(Integer::intValue).toArray();
                ctx.writeAndFlush(new ClientboundRemoveEntitiesPacket(ids));
            }
            pending.clear();
        }
    }
}

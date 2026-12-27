package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntSupplier;
import java.util.function.IntPredicate;
import org.bukkit.inventory.ItemStack;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/** Per-item PvP death-drop rolls, shared by the configured match death path. */
final class PvpDrops {
    private PvpDrops() {}

    // Snapshot before death dispatch finishes. A respawn or despawn on the next tick
    // must not change the origin, the pose used for eye height, or the room rule.
    record Scatter(Location origin, boolean vanilla) {
        void spawn(List<ItemStack> stacks) {
            var world = origin.getWorld();
            if (world == null) return;
            for (var stack : stacks) {
                if (!vanilla) {
                    world.dropItemNaturally(origin, stack);
                    continue;
                }
                var random = ThreadLocalRandom.current();
                var motion = velocity(random.nextFloat(), random.nextFloat());
                world.dropItem(origin, stack, item -> {
                    item.setVelocity(motion);
                    item.setPickupDelay(40);
                });
            }
        }
    }

    static Scatter scatter(LivingEntity victim, PvpRules rules) {
        boolean vanilla = rules.vanillaDropSpread();
        var origin = vanilla ? victim.getEyeLocation().subtract(0, .3F, 0) : victim.getLocation();
        return new Scatter(origin.clone(), vanilla);
    }

    // LivingEntity.createItemStackToDrop(randomMotion=true) in 1.21.11.
    static Vector velocity(float radial, float turn) {
        float speed = radial * .5F;
        double angle = turn * (float) (2 * Math.PI);
        return new Vector(-Math.sin(angle) * speed, .2F, Math.cos(angle) * speed);
    }

    static List<ItemStack> select(List<ItemStack> eventDrops, int chance) {
        return select(eventDrops, chance, () -> ThreadLocalRandom.current().nextInt(100));
    }

    static List<ItemStack> select(List<ItemStack> eventDrops, int chance, IntSupplier rolls) {
        if (eventDrops == null || eventDrops.isEmpty()) return List.of();
        var indexes=selectIndexes(eventDrops.size(),index->{
            ItemStack stack=eventDrops.get(index);
            return stack!=null&&!stack.isEmpty();
        },chance,rolls);
        var selected = new ArrayList<ItemStack>();
        for(int index:indexes){
            ItemStack stack=eventDrops.get(index);
            if(stack!=null&&!stack.isEmpty())selected.add(stack.clone());
        }
        return List.copyOf(selected);
    }

    /** Pure per-slot chance selection, kept independent of Bukkit's item registry for unit tests. */
    static List<Integer> selectIndexes(int count,IntPredicate occupied,int chance,IntSupplier rolls){
        int percent=Math.clamp(chance,0,100);
        if(count<=0||percent==0)return List.of();
        var selected=new ArrayList<Integer>();
        for(int index=0;index<count;index++){
            if(!occupied.test(index))continue;
            if(percent==100||passes(percent,rolls.getAsInt()))selected.add(index);
        }
        return List.copyOf(selected);
    }

    static boolean passes(int chance, int roll) {
        return roll >= 0 && roll < 100 && roll < Math.clamp(chance, 0, 100);
    }
}

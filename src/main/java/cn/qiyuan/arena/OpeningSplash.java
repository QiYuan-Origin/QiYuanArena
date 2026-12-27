package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import org.bukkit.Effect;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Round-start self splashes: use real bottles, never target the opponent or a spectator. */
final class OpeningSplash {
    private OpeningSplash() {}
    private record Bottle(int slot,List<PotionEffect> effects,int color) {}
    private record Candidate(Bottle bottle,PotionEffect effect) {}
    static int duration(int ticks){return ticks<0?Integer.MAX_VALUE:ticks;}

    static void apply(Player player){
        var inventory=player.getInventory();
        var candidates=new ArrayList<Candidate>();
        for(int slot=0;slot<=40;slot++){
            if(slot>=36&&slot<40)continue;
            var stack=inventory.getItem(slot);
            if(stack==null||stack.getType()!=Material.SPLASH_POTION||!(stack.getItemMeta() instanceof PotionMeta meta))continue;
            var effects=meta.getAllEffects();
            if(effects.isEmpty()||effects.stream().anyMatch(e->e.getType().isInstant()
                    ||e.getType().getEffectCategory()!=PotionEffectType.Category.BENEFICIAL))continue;
            Bottle bottle=new Bottle(slot,effects,meta.computeEffectiveColor().asRGB());
            for(var effect:effects)candidates.add(new Candidate(bottle,effect));
        }
        candidates.sort(Comparator.<Candidate>comparingInt(c->c.effect.getAmplifier())
                .thenComparingInt(c->duration(c.effect.getDuration()))
                .thenComparingInt(c->c.bottle.effects.size()).reversed());
        var applied=new HashSet<PotionEffectType>();
        var used=new HashSet<Integer>();
        for(Candidate c:candidates){
            var effect=c.effect;
            if(applied.contains(effect.getType()))continue;
            var active=player.getPotionEffect(effect.getType());
            if(active!=null&&(active.getAmplifier()>effect.getAmplifier()
                    ||active.getAmplifier()==effect.getAmplifier()&&duration(active.getDuration())>=duration(effect.getDuration())))continue;
            var bottle=c.bottle;
            var stack=inventory.getItem(bottle.slot);
            if(!used.contains(bottle.slot)&&(stack==null||stack.getType()!=Material.SPLASH_POTION))continue;
            if(!player.addPotionEffect(effect))continue;
            applied.add(effect.getType());
            if(!used.add(bottle.slot))continue;
            inventory.setItem(bottle.slot,stack.getAmount()==1?null:stack.subtract(1));
            player.getWorld().playEffect(player.getLocation(),Effect.POTION_BREAK,bottle.color);
        }
    }
}

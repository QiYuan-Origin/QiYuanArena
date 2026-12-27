package cn.qiyuan.arena;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.ConfigurationSection;

/** Render only the immutable values sent by the challenger, never either player's current preferences. */
final class PvpInvitation {
    private PvpInvitation(){}
    static Component details(ArenaPlugin plugin,String kit,PvpRules r){
        var text=plugin.text;
        var lines=lines(plugin.files.messages,kit,r);
        return text.parse(text.message("pvp-invitation")).hoverEvent(text.parse(String.join("\n",lines)));
    }
    static List<String> lines(ConfigurationSection c,String kit,PvpRules r){
        if(BedWars.kit(kit))r=BedWars.rules(r);
        var k=r.kb();
        Map<String,String> values=new HashMap<>();
        values.put("mode",label(c,k.mode().name().toLowerCase(Locale.ROOT)));
        values.put("horizontal",String.valueOf(k.horizontal()));
        values.put("vertical",String.valueOf(k.vertical()));
        values.put("sprint",String.valueOf(k.sprint()));
        values.put("air",String.valueOf(k.air()));
        values.put("kbSync",toggle(c,k.sync()));
        values.put("crystals",toggle(c,r.crystals()));
        values.put("positions",toggle(c,r.positions()));
        values.put("rewind",time(c,r.rewindMs()));
        values.put("arrows",toggle(c,r.arrows()));
        values.put("shields",toggle(c,r.shields()));
        values.put("shield",time(c,r.shieldMs()));
        values.put("items",toggle(c,r.items()));
        values.put("totem",time(c,r.totemMs()));
        values.put("pearl",radius(c,r.pearlRadius()));
        values.put("wind",radius(c,r.windRadius()));
        values.put("momentum",toggle(c,r.momentum()));
        values.put("startFood",String.valueOf(r.startFood()));
        values.put("crafting",toggle(c,r.crafting()));
        values.put("placing",toggle(c,r.placing()));
        values.put("mining",toggle(c,r.mining()));
        boolean legacy=LegacyKits.contains(kit);
        if(legacy){
            values.put("blockHit",toggle(c,r.legacy().block()));
            values.put("rodDamage",r.legacy().damageText());
            values.put("muteModern",toggle(c,r.legacy().mute()));
            for(var field:LegacyKnockback.Field.values())values.put("kb-"+field.key,r.legacy().kb().label(field));
        }
        var result=new ArrayList<>(c.getStringList(legacy?"pvp-legacy":"pvp-summary"));
        var a=r.arrowRules();
        values.put("arrowVisuals",toggle(c,a.visuals()));
        values.put("arrowMode",c.getString("pvp-arrow-modes."+a.mode().name(),""));
        values.put("arrowBow",toggle(c,a.bow()));
        values.put("arrowCrossbow",toggle(c,a.crossbow()));
        values.put("arrowShield",toggle(c,a.shield()));
        values.put("arrowKb",toggle(c,a.knockback()));
        result.addAll(c.getStringList("pvp-arrow-summary"));
        if(a.mode()==ArrowRules.Mode.CUSTOM){
            values.put("arrowInitial",BigDecimal.valueOf(a.initial(),2).toPlainString());
            values.put("arrowMax",BigDecimal.valueOf(a.maximum(),2).toPlainString());
            values.put("arrowGrowth",BigDecimal.valueOf(a.growth(),2).toPlainString());
            values.put("arrowDelay",String.valueOf(a.delay()));
            result.add(c.getString("pvp-arrow-custom",""));
        }
        result.addAll(c.getStringList("pvp-gameplay"));
        if("spearmace".equals(kit))result.add(c.getString("pvp-momentum",""));
        result.replaceAll(line->{
            String s=line;
            for(var v:values.entrySet())s=s.replace("{"+v.getKey()+"}",v.getValue());
            return s;
        });
        return result;
    }
    private static String label(ConfigurationSection c,String key){return c.getString("pvp-labels."+key,"");}
    private static String toggle(ConfigurationSection c,boolean enabled){return label(c,enabled?"on":"off");}
    private static String time(ConfigurationSection c,int ms){
        return ms==0?toggle(c,false):label(c,"milliseconds").replace("{value}",String.valueOf(ms));
    }
    private static String radius(ConfigurationSection c,double amount){
        return amount==0?label(c,"vanilla"):label(c,"radius").replace("{value}",BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString());
    }
}

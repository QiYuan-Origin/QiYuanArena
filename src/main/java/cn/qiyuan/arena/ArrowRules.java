package cn.qiyuan.arena;

import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;

/** Supplement native misses only. Never undo an accepted native collision. */
record ArrowRules(boolean visuals, Mode mode, int initial, int maximum, int growth, int delay,
                  boolean bow, boolean crossbow, boolean shield, boolean knockback) {
    enum Mode { VANILLA, LEGACY, COMPETITIVE, CUSTOM }
    static final ArrowRules DEFAULT = new ArrowRules(true,Mode.VANILLA,10,30,5,2,true,true,true,true);
    ArrowRules {
        java.util.Objects.requireNonNull(mode);
        maximum=Math.clamp(maximum,0,30);
        initial=Math.clamp(initial,0,maximum);
        growth=Math.clamp(growth,0,30);
        delay=Math.clamp(delay,0,20);
    }
    double margin(int age, boolean cross) {
        double nativeMargin=Math.clamp((age-2)/20.0,0,0.3);
        if(cross?!crossbow:!bow) return nativeMargin;
        double selected=switch(mode){
            case VANILLA -> nativeMargin;
            case LEGACY -> 0.30;
            case COMPETITIVE -> Math.min(0.30, (10+5.0*Math.max(0,age-2))/100);
            case CUSTOM -> Math.min(maximum,initial+(double)growth*Math.max(0,age-delay))/100;
        };
        return Math.max(nativeMargin,selected);
    }
    private static int hundredths(ConfigurationSection c,String key,double fallback){
        double v=c.getDouble("arrow-collision."+key,fallback);
        return (int)Math.round(Math.clamp(Double.isFinite(v)?v:fallback,0,0.30)*100);
    }
    static ArrowRules read(ConfigurationSection c){
        String path="arrow-collision.";
        return new ArrowRules(c.getBoolean("arrow-visuals",true),
            Mode.valueOf(c.getString(path+"mode","VANILLA").trim().toUpperCase(Locale.ROOT)),
            hundredths(c,"initial-margin",.10),hundredths(c,"maximum-margin",.30),hundredths(c,"growth-per-tick",.05),
            c.getInt(path+"growth-delay-ticks",2),c.getBoolean(path+"bow",true),c.getBoolean(path+"crossbow",true),
            c.getBoolean("arrow-shield-protection",true),c.getBoolean("arrow-forward-kb",true));
    }
    void save(Map<String,Object> fields){
        String path="arrow-collision.";
        fields.put("arrow-visuals",visuals);
        fields.put(path+"mode",mode.name());
        fields.put(path+"initial-margin",initial/100.0);
        fields.put(path+"maximum-margin",maximum/100.0);
        fields.put(path+"growth-per-tick",growth/100.0);
        fields.put(path+"growth-delay-ticks",delay);
        fields.put(path+"bow",bow);
        fields.put(path+"crossbow",crossbow);
        fields.put("arrow-shield-protection",shield);
        fields.put("arrow-forward-kb",knockback);
    }
    ArrowRules change(String key,boolean right,boolean fine){
        int dir=right?-1:1, step=dir*(fine?1:5);
        int start=initial,cap=maximum,rate=growth,wait=delay;
        Mode next=mode;
        switch(key){
            case "mode" -> next=Mode.values()[Math.floorMod(mode.ordinal()+dir,Mode.values().length)];
            case "initial" -> start=Math.clamp(initial+step,0,cap);
            case "maximum" -> cap=Math.clamp(maximum+step,start,30);
            case "growth" -> rate=Math.clamp(growth+step,0,30);
            case "delay" -> wait=Math.clamp(delay+dir,0,20);
            case "visuals","bow","crossbow","shield","knockback" -> { }
            default -> throw new IllegalArgumentException(key);
        }
        return new ArrowRules(visuals^key.equals("visuals"),next,start,cap,rate,wait,
            bow^key.equals("bow"),crossbow^key.equals("crossbow"),shield^key.equals("shield"),knockback^key.equals("knockback"));
    }
}

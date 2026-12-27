package cn.qiyuan.arena;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

/** Absolute velocity values (blocks/tick), separate from the modern percentage multipliers. */
record LegacyKnockback(Map<Field,Integer> values) {
    enum Field {
        HORIZONTAL("horizontal",40,150), VERTICAL("vertical",40,100), CAP("vertical-limit",40,150),
        SPRINT_H("sprint-horizontal",50,150), SPRINT_V("sprint-vertical",10,100),
        RETAIN("retain",50,100), AIR("air",100,200),
        ROD_H("rod-horizontal",40,150), ROD_V("rod-vertical",40,100);
        final String key;
        final int initial,max;
        Field(String key,int initial,int max){this.key=key;this.initial=initial;this.max=max;}
        String path(){return "legacy.kb."+key;}
        boolean percent(){return this==RETAIN||this==AIR;}
        double number(int value){return percent()?value:value/100D;}
        String label(int value){
            return percent()?value+"%":BigDecimal.valueOf(value,2).stripTrailingZeros().toPlainString();
        }
    }
    static final LegacyKnockback DEFAULT=new LegacyKnockback(Map.of());
    LegacyKnockback {
        var all=new EnumMap<Field,Integer>(Field.class);
        for(Field f:Field.values())all.put(f,Math.clamp(values.getOrDefault(f,f.initial),0,f.max));
        values=Map.copyOf(all);
    }
    static LegacyKnockback read(ConfigurationSection pvp){
        var next=new EnumMap<Field,Integer>(Field.class);
        for(Field f:Field.values()){
            double v=pvp.getDouble(f.path(),f.number(f.initial));
            if(Double.isFinite(v))next.put(f,(int)Math.round(Math.clamp(v,0,f.number(f.max))*(f.percent()?1:100)));
        }
        return new LegacyKnockback(next);
    }
    void save(Map<String,Object> fields){
        for(Field f:Field.values())fields.put(f.path(),f.number(values.get(f)));
    }
    String label(Field f){return f.label(values.get(f));}
    LegacyKnockback change(Field f,boolean right,boolean shift){
        var next=new EnumMap<>(values);
        int delta=(right?-1:1)*(shift?5:1);
        next.put(f,Math.clamp(values.get(f)+delta,0,f.max));
        return new LegacyKnockback(next);
    }
    private double value(Field field){return values.get(field)/100D;}

    // Paper expects the change in velocity, not the absolute result. Apply drag just once,
    // then add the sprint/enchantment boost along the attacker's facing direction.
    Vector impulse(Vector velocity,Vector direction,double yaw,boolean grounded,boolean rod,boolean sprint,int enchant){
        double radians=Math.toRadians(yaw);
        double facingX=-Math.sin(radians),facingZ=Math.cos(radians);
        double distance=Math.hypot(direction.getX(),direction.getZ());
        double dx=distance>1e-7?direction.getX()/distance:facingX;
        double dz=distance>1e-7?direction.getZ()/distance:facingZ;
        double retained=value(Field.RETAIN);
        double scale=grounded?1:value(Field.AIR);
        double h=value(rod?Field.ROD_H:Field.HORIZONTAL)*scale;
        double v=value(rod?Field.ROD_V:Field.VERTICAL)*scale;
        int boost=rod?0:(sprint?1:0)+Math.clamp(enchant,0,10);
        double extra=boost*value(Field.SPRINT_H)*scale;
        // A stationary player on solid ground still reports a small negative gravity term.
        // Only real vertical movement should be retained. The rod has its own launch speed.
        double previousY=grounded?Math.max(0,velocity.getY()):velocity.getY();
        double cap=rod?Math.max(v,value(Field.CAP)):value(Field.CAP);
        double y=Math.min(cap,previousY*retained+v);
        if(boost>0)y+=value(Field.SPRINT_V)*scale;
        return new Vector(velocity.getX()*retained+h*dx+extra*facingX,y,
                velocity.getZ()*retained+h*dz+extra*facingZ).subtract(velocity);
    }
}

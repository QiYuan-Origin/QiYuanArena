package cn.qiyuan.arena;

import java.util.Locale;
import java.util.Objects;
import org.bukkit.configuration.ConfigurationSection;

/** One immutable rule set per pending invitation or active match. All times are milliseconds. */
record PvpRules(boolean crystals, Kb kb, boolean positions, int rewindMs, boolean arrows,
                boolean shields, int shieldMs, boolean items, int totemMs,
                double pearlRadius, double windRadius, boolean momentum, Gameplay gameplay, Legacy legacy, ArrowRules arrowRules) {
    record Legacy(boolean block, double rodDamage, boolean mute, LegacyKnockback kb) {
        Legacy(boolean block,double rodDamage,boolean mute){this(block,rodDamage,mute,LegacyKnockback.DEFAULT);}
        Legacy withKb(LegacyKnockback next){return new Legacy(block,rodDamage,mute,next);}
        Legacy {
            Objects.requireNonNull(kb);
            rodDamage=Double.isFinite(rodDamage)?Math.round(Math.clamp(rodDamage,0D,10D)*10)/10D:0;
        }
        static final Legacy DEFAULT=new Legacy(true,0,true);
        String damageText(){return java.math.BigDecimal.valueOf(rodDamage).stripTrailingZeros().toPlainString();}
    }
    PvpRules(boolean crystals,Kb kb,boolean positions,int rewindMs,boolean arrows,boolean shields,int shieldMs,
             boolean items,int totemMs,double pearlRadius,double windRadius,boolean momentum,Gameplay gameplay){
        this(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,Legacy.DEFAULT,ArrowRules.DEFAULT);
    }
    PvpRules withLegacy(Legacy value){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,value,arrowRules);
    }
    PvpRules withArrowRules(ArrowRules rules){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,rules);
    }
    // Apply to every entry point, including old invitations and saved personal settings.
    static PvpRules forMode(String kit,PvpRules source){
        if("kakeng".equals(kit))return source.withPlacing(true).withMining(true);
        if("rogue-draft".equals(kit))return source.withGameplay(new Gameplay(20,20,false,false,false,
                0,source.vanillaDropSpread(),WindWall.DISABLED));
        return source;
    }
    enum WindWall { DISABLED, ENABLED }
    WindWall windWall(){return gameplay.windWall();}
    boolean windWallEnabled(){return windWall()==WindWall.ENABLED;}
    PvpRules withWindWall(WindWall mode){
        return withGameplay(new Gameplay(startFood(),startSaturation(),crafting(),placing(),mining(),
                playerDropChance(),vanillaDropSpread(),mode));
    }
    record Gameplay(int startFood, int startSaturation, boolean crafting, boolean placing, boolean mining,
                    int playerDropChance, boolean vanillaDropSpread, WindWall windWall) {
        Gameplay {
            Objects.requireNonNull(windWall);
            startFood=Math.clamp(startFood,0,20);
            // Food level and saturation are separate match settings. Keep the
            // requested saturation when food is changed independently.
            startSaturation=Math.clamp(startSaturation,0,20);
            playerDropChance=Math.clamp(playerDropChance,0,100);
        }
    }
    int startFood(){return gameplay.startFood();}
    int startSaturation(){return gameplay.startSaturation();}
    boolean crafting(){return gameplay.crafting();}
    boolean placing(){return gameplay.placing();}
    boolean mining(){return gameplay.mining();}
    boolean vanillaDropSpread(){return gameplay.vanillaDropSpread();}
    PvpRules withVanillaDropSpread(boolean enabled){
        return withGameplay(new Gameplay(startFood(),startSaturation(),crafting(),placing(),mining(),
                playerDropChance(),enabled,windWall()));
    }
    int playerDropChance(){return gameplay.playerDropChance();}
    PvpRules withPlayerDropChance(int value){return withGameplay(new Gameplay(startFood(),startSaturation(),crafting(),placing(),mining(),value,vanillaDropSpread(),windWall()));}
    private PvpRules withGameplay(Gameplay next){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,next,legacy,arrowRules);
    }
    PvpRules withStartFood(int value){return withGameplay(new Gameplay(value,startSaturation(),crafting(),placing(),mining(),playerDropChance(),vanillaDropSpread(),windWall()));}
    PvpRules withStartSaturation(int value){return withGameplay(new Gameplay(startFood(),value,crafting(),placing(),mining(),playerDropChance(),vanillaDropSpread(),windWall()));}
    PvpRules withCrafting(boolean value){return withGameplay(new Gameplay(startFood(),startSaturation(),value,placing(),mining(),playerDropChance(),vanillaDropSpread(),windWall()));}
    PvpRules withPlacing(boolean value){return withGameplay(new Gameplay(startFood(),startSaturation(),crafting(),value,mining(),playerDropChance(),vanillaDropSpread(),windWall()));}
    PvpRules withMining(boolean value){return withGameplay(new Gameplay(startFood(),startSaturation(),crafting(),placing(),value,playerDropChance(),vanillaDropSpread(),windWall()));}

    enum KbMode { VANILLA, SYNC, LOW, HIGH, CUSTOM }
    record Kb(KbMode mode,boolean sync,int horizontal,int vertical,int sprint,int air) {
        Kb {
            Objects.requireNonNull(mode);
            if(mode!=KbMode.CUSTOM){
                sync=mode!=KbMode.VANILLA;
                horizontal=switch(mode){case LOW->80;case HIGH->120;default->100;};
                vertical=switch(mode){case LOW->90;case HIGH->110;default->100;};
                sprint=100;air=100;
            }
            horizontal=percent(horizontal);vertical=percent(vertical);
            sprint=percent(sprint);air=percent(air);
        }
        static Kb preset(KbMode mode){return new Kb(mode,true,100,100,100,100);}
        private static int percent(int value){return Math.clamp(value,0,200);}
    }
    PvpRules {
        Objects.requireNonNull(kb);Objects.requireNonNull(gameplay);Objects.requireNonNull(legacy);Objects.requireNonNull(arrowRules);
        rewindMs=Math.clamp(rewindMs,0,150);
        shieldMs=shields?Math.clamp(shieldMs,0,150):0;
        totemMs=Math.clamp(totemMs,0,150);
        pearlRadius=radius(pearlRadius);windRadius=radius(windRadius);
    }
    private static double radius(double value){
        return Double.isFinite(value)?Math.round(Math.clamp(value,0D,0.5D)*100.0)/100.0:0;
    }
    private static final PvpRules STANDARD=new PvpRules(true,Kb.preset(KbMode.SYNC),true,0,true,true,100,true,0,0,0,true,new Gameplay(20,20,true,true,true,0,false,WindWall.DISABLED));
    static PvpRules defaults(){return STANDARD;}
    static PvpRules read(ConfigurationSection config){
        var c=config.getConfigurationSection("pvp");
        if(c==null)return defaults();
        WindWall wall;
        // Old Kit snapshots may still contain AUTO even before a config migration runs.
        String wallMode=c.getString("wind-wall","DISABLED").strip().toUpperCase(Locale.ROOT);
        try{wall=wallMode.equals("AUTO")?WindWall.DISABLED:WindWall.valueOf(wallMode);}
        catch(IllegalArgumentException e){throw new IllegalArgumentException("pvp.wind-wall 必须为 ENABLED 或 DISABLED",e);}
        KbMode mode;
        try{mode=KbMode.valueOf(c.getString("kb.mode","SYNC").toUpperCase(Locale.ROOT));}
        catch(IllegalArgumentException e){throw new IllegalArgumentException("pvp.kb.mode 的击退模式无效",e);}
        Kb k=new Kb(mode,c.getBoolean("kb.sync",true),c.getInt("kb.horizontal",100),
                c.getInt("kb.vertical",100),c.getInt("kb.sprint",100),c.getInt("kb.air",100));
        return new PvpRules(c.getBoolean("crystals",true),k,c.getBoolean("positions",true),
                c.getInt("rewind-ms",0),c.getBoolean("arrows",true),c.getBoolean("shields",true),
                c.getInt("shield-ms",100),c.getBoolean("items",true),c.getInt("totem-ms",0),
                c.getDouble("pearl-extra-radius",0),c.getDouble("wind-extra-radius",0),c.getBoolean("momentum",true),
                new Gameplay(c.getInt("start-food",20),c.getInt("start-saturation",c.getInt("start-food",20)),
                        c.getBoolean("crafting",true),
                        c.getBoolean("placing",true),c.getBoolean("mining",true),
                        c.getInt("player-drop-chance",0),c.getBoolean("vanilla-drop-spread",false),wall),
                new Legacy(c.getBoolean("legacy.block-hit",true),c.getDouble("legacy.rod-damage",0),
                        c.getBoolean("legacy.mute-modern-sounds",true),LegacyKnockback.read(c)),ArrowRules.read(c));
    }
    // Only the edited values belong to the Kit. All other values keep following server defaults.
    private java.util.Map<String,Object> values(){
        var fields=new java.util.LinkedHashMap<String,Object>();
        fields.put("crystals",crystals);fields.put("positions",positions);fields.put("rewind-ms",rewindMs);
        fields.put("arrows",arrows);fields.put("shields",shields);fields.put("shield-ms",shieldMs);
        fields.put("items",items);fields.put("totem-ms",totemMs);fields.put("momentum",momentum);
        fields.put("pearl-extra-radius",pearlRadius);fields.put("wind-extra-radius",windRadius);
        fields.put("kb.mode",kb.mode().name());fields.put("kb.sync",kb.sync());
        fields.put("kb.horizontal",kb.horizontal());fields.put("kb.vertical",kb.vertical());
        fields.put("kb.sprint",kb.sprint());fields.put("kb.air",kb.air());
        fields.put("start-food",startFood());fields.put("start-saturation",startSaturation());fields.put("crafting",crafting());
        fields.put("placing",placing());fields.put("mining",mining());
        fields.put("player-drop-chance",playerDropChance());
        fields.put("vanilla-drop-spread",vanillaDropSpread());
        fields.put("wind-wall",windWall().name());
        fields.put("legacy.block-hit",legacy.block());
        fields.put("legacy.rod-damage",legacy.rodDamage());
        fields.put("legacy.mute-modern-sounds",legacy.mute());
        legacy.kb().save(fields);
        arrowRules.save(fields);
        return fields;
    }
    // Preserve only the caller's changes when switching Kits. A KB preset or shield
    // mode is a single control even though it occupies several configuration keys.
    PvpRules switchDefaults(PvpRules previous,PvpRules next){
        if(equals(previous))return next;
        var old=previous.values();
        var overlay=new org.bukkit.configuration.MemoryConfiguration();
        next.values().forEach((k,v)->overlay.set("pvp."+k,v));
        values().forEach((field,value)->{
            boolean edited=field.startsWith("kb.")?!kb.equals(previous.kb)
                    :field.equals("shields")||field.equals("shield-ms")?
                    shields!=previous.shields||shieldMs!=previous.shieldMs:!value.equals(old.get(field));
            if(edited)overlay.set("pvp."+field,value);
        });
        return read(overlay);
    }
    static PvpRules forKit(ArenaPlugin plugin,String key){
        return forKit(plugin.getConfig(),plugin.files.kits,key);
    }
    static PvpRules forKit(ConfigurationSection config,ConfigurationSection kits,String key){
        PvpRules base=read(config);
        if(key==null||key.isEmpty())return base;
        var section=kits.getConfigurationSection("admin-pvp."+key);
        if(section==null)return base;
        var merged=new org.bukkit.configuration.MemoryConfiguration();
        base.values().forEach((field,value)->merged.set("pvp."+field,section.get(field,value)));
        return read(merged);
    }
    void saveKit(ConfigurationSection kits,String key,PvpRules base){
        var defaults=base.values();
        String path="admin-pvp."+key;
        kits.set(path,null);
        values().forEach((field,value)->{
            if(!value.equals(defaults.get(field))||field.startsWith("kb.")&&!kb.equals(base.kb))
                kits.set(path+"."+field,value);
        });
    }
    static PvpRules match(ArenaPlugin plugin,int mode,String kit,PvpRules requested){
        if(customRules(mode) && requested!=null)return requested;
        var resolved=forKit(plugin,kit);
        if(mode==0 && LegacyKits.uhc(kit) && !plugin.files.kits.contains("admin-pvp."+kit+".crafting"))
            return resolved.withCrafting(plugin.getConfig().getBoolean("pvp.uhc-match-crafting",false));
        return resolved;
    }
    private static boolean customRules(int mode){
        return mode==1||mode==2||mode==4;
    }
    static PvpRules select(int mode,ConfigurationSection config,PvpRules requested){
        return customRules(mode)&&requested!=null?requested:read(config);
    }
    static PvpRules select(int mode,String kit,ConfigurationSection config,PvpRules requested){
        var rules=select(mode,config,requested);
        return mode==0 && LegacyKits.uhc(kit)
                ?rules.withCrafting(config.getBoolean("pvp.uhc-match-crafting",false)):rules;
    }
    PvpRules withCrystals(boolean v){
        return new PvpRules(v,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withKb(Kb v){
        return new PvpRules(crystals,v,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withPositions(boolean v){
        return new PvpRules(crystals,kb,v,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withRewindMs(int v){
        return new PvpRules(crystals,kb,positions,v,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withArrows(boolean v){
        return new PvpRules(crystals,kb,positions,rewindMs,v,shields,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withShields(boolean v){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,v,shieldMs,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withShieldMs(int v){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,v,items,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withItems(boolean v){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,v,totemMs,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withTotemMs(int v){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,v,pearlRadius,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withPearlRadius(double v){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,v,windRadius,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withWindRadius(double v){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,v,momentum,gameplay,legacy,arrowRules);
    }
    PvpRules withMomentum(boolean v){
        return new PvpRules(crystals,kb,positions,rewindMs,arrows,shields,shieldMs,items,totemMs,pearlRadius,windRadius,v,gameplay,legacy,arrowRules);
    }
}

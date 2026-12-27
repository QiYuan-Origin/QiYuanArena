package cn.qiyuan.arena;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArrowRulesTest {
    @Test void modeCycleAndCurve(){
        var v=ArrowRules.DEFAULT;
        var legacy=v.change("mode",false,false);
        var comp=legacy.change("mode",false,false);
        var custom=v.change("mode",true,false);
        assertEquals(custom,comp.change("mode",false,false));
        assertEquals(v,custom.change("mode",false,false));
        for(int tick=1;tick<=10;tick++){
            assertEquals(Math.clamp((tick-2)*.05,0,.30),v.margin(tick,false),1e-8);
            assertEquals(.3,legacy.margin(tick,true));
            assertEquals(Math.clamp(tick*.05,.10,.30),comp.margin(tick,false),1e-8);
            assertEquals(comp.margin(tick,true),custom.margin(tick,true));
        }
        assertEquals(0,legacy.change("bow",true,false).margin(1,false));
        assertEquals(0,legacy.change("crossbow",false,false).margin(1,true));
        assertEquals(.11,custom.change("initial",false,true).margin(1,true),1e-8);
    }
    @Test void independentKitRoundTripAndLabels() throws Exception {
        var cfg=ConfigTest.resource("config.yml");
        var base=PvpRules.read(cfg);
        var kits=new YamlConfiguration();
        var a=base.arrowRules();
        for(String key:java.util.List.of("visuals","mode","growth","initial","maximum","delay","shield","knockback","crossbow"))
            a=a.change(key,true,true);
        var rules=base.withArrows(false).withArrowRules(a).withItems(false).withPositions(false);
        rules.saveKit(kits,"uhc",base);
        assertEquals(rules,PvpRules.forKit(cfg,kits,"uhc"));
        assertEquals(base,PvpRules.forKit(cfg,kits,"sword"));
        assertEquals(a,rules.switchDefaults(base,base.withMining(false)).arrowRules());
        var lines=String.join(" ",PvpInvitation.lines(ConfigTest.resource("messages.yml"),"uhc",rules));
        assertTrue(lines.contains("自定义"));
        assertFalse(lines.contains("{"));
    }
    @Test void crossingAndStationaryEdgeAreDifferent(){
        var from=new Vector(0,1,0); var to=new Vector(0,1,4);
        var box=new BoundingBox(.19,0,1.7,.79,1.8,2.3);
        assertFalse(Double.isFinite(PvpArrowsGeometry.sweep(from,to,box,box,false,.10)));
        assertTrue(Double.isFinite(PvpArrowsGeometry.sweep(from,to,box,box,false,.30)));
        assertEquals(.19,box.getMinX());
        var left=box.clone().shift(-.98,0,0);
        assertTrue(Double.isFinite(PvpArrowsGeometry.sweep(from,to,left,box,true,0)));
        assertFalse(Double.isFinite(PvpArrowsGeometry.sweep(from,to,left,box,false,0)));
    }
    @Test void menuLayoutAndOldConfiguration() throws Exception {
        var menu=ConfigTest.resource("menus/main.yml");
        var fields=menu.getConfigurationSection("pvp.arrow-settings.fields");
        var slots=new java.util.HashSet<Integer>();
        assertTrue(slots.add(menu.getInt("pvp.arrow-settings.back")));
        for(String key:fields.getKeys(false))assertTrue(slots.add(fields.getInt(key+".slot")));
        assertEquals(12,slots.size());
        assertTrue(slots.stream().allMatch(i->i>=0 && i<45));
        var owner=new YamlConfiguration();
        owner.set("pvp.arrows",false);
        FilesConfig.merge(owner,ConfigTest.resource("config.yml"));
        assertFalse(PvpRules.read(owner).arrows());
        assertEquals(ArrowRules.DEFAULT,PvpRules.read(owner).arrowRules());
    }
}

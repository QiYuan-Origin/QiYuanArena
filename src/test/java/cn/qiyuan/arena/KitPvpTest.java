package cn.qiyuan.arena;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KitPvpTest {
    @Test void customProfileRoundTripsAndNeverLeaksAcrossKits() throws Exception {
        var global=new YamlConfiguration();
        var kits=new YamlConfiguration();
        var base=PvpRules.read(global);
        var profile=base.withKb(new PvpRules.Kb(PvpRules.KbMode.CUSTOM,false,73,91,112,145))
                .withCrafting(false).withStartFood(14).withStartSaturation(7).withPlayerDropChance(63).withArrows(false).withPositions(false)
                .withShields(false).withMining(false)
                .withWindRadius(.25).withPearlRadius(.45).withRewindMs(75).withTotemMs(50);
        profile.saveKit(kits,"bow",base);
        var saved=new YamlConfiguration();
        saved.loadFromString(kits.saveToString());
        assertEquals(profile,PvpRules.forKit(global,saved,"bow"));
        assertEquals(base,PvpRules.forKit(global,saved,"sword"));
        assertFalse(saved.contains("admin-pvp.bow.placing"));
        global.set("pvp.placing",false);
        assertFalse(PvpRules.forKit(global,saved,"bow").placing());
        base.saveKit(saved,"bow",base);
        assertFalse(saved.contains("admin-pvp.bow"));
    }

    @Test void changingKitKeepsOnlyLocalEditsAndCompleteControlGroups(){
        var old=PvpRules.defaults().withStartFood(12).withMining(false);
        var next=PvpRules.defaults().withStartFood(9).withShieldMs(0).withShields(false)
                .withKb(PvpRules.Kb.preset(PvpRules.KbMode.LOW));
        assertEquals(next,old.switchDefaults(old,next));
        var local=old.withShieldMs(50).withCrafting(false).withStartSaturation(9).withPlayerDropChance(22)
                .withKb(PvpRules.Kb.preset(PvpRules.KbMode.CUSTOM));
        assertEquals(next.withShields(true).withShieldMs(50).withCrafting(false).withStartSaturation(9)
                .withPlayerDropChance(22).withKb(local.kb()),local.switchDefaults(old,next));
    }

    @Test void settingsNeverInventPanesForUnboundCells(){
        var page=new Menus.Page(java.util.UUID.randomUUID(),"arena-settings");
        page.studioId="arena-settings-team";
        var slot=new YamlConfiguration();
        for(int n=0;n<54;n++){
            assertFalse(Studio.fallbackControl(page,n,n,54,null));
            slot.set("model","minecraft:lime_stained_glass_pane");
            assertFalse(Studio.fallbackControl(page,n,n,54,slot));
            for(String key:java.util.List.of("deleted","decoration","source")){
                slot.set(key,true);
                assertFalse(Studio.fallbackControl(page,n,n,54,slot));
                slot.set(key,null);
            }
        }
    }
}

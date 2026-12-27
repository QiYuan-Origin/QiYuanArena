package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class PlayerSettingsTest {
    @Test void onlyValidTicks(){
        assertEquals(0,PlayerSettings.parseTick("0"));assertEquals(23999,PlayerSettings.parseTick("23999"));
        for(String bad:List.of("24000","-1","12:30","99999999999999","1.5","cancel",""))assertEquals(-1,PlayerSettings.parseTick(bad));
        assertEquals(List.of(-1,1000,6000,12000,18000),PlayerSettings.TIMES);
    }
    @Test void weatherPerViewerAndScope(){
        for(boolean playing:List.of(false,true)){
            for(int scope=0;scope<=1;scope++){
                assertNull(PlayerSettings.weatherFor(0,scope,playing));
                assertNull(PlayerSettings.weatherFor(99,scope,playing));
                boolean applies=scope==1||playing;
                assertEquals(applies?org.bukkit.WeatherType.CLEAR:null,PlayerSettings.weatherFor(1,scope,playing));
                assertEquals(applies?org.bukkit.WeatherType.DOWNFALL:null,PlayerSettings.weatherFor(2,scope,playing));
            }
        }
    }
    @Test void settingsUpgradeAddsWeatherWithoutReplacingOwnersButtons()throws Exception{
        var defaults=ConfigTest.resource("menus/main.yml");
        var menu=new org.bukkit.configuration.file.YamlConfiguration();
        menu.set("config_version",10);
        menu.set("preferences.time.name","我的天空");
        FilesConfig.merge(menu,defaults);
        assertEquals("我的天空",menu.getString("preferences.time.name"));
        var slots=new HashSet<Integer>();
        slots.add(menu.getInt("preferences.exit"));
        for(String key:List.of("sidebar","boss","time","duel","watch","shadow","health-shadow","weather")){
            assertTrue(slots.add(menu.getInt("preferences."+key+".slot")),key);
            assertEquals(PlayerSettings.optionCount(key),menu.getStringList("preferences."+key+".options").size(),key);
        }
        assertEquals(List.of("仅局内","全部"),menu.getStringList("preferences.weather-scope.options"));
        assertEquals(List.of("跟随世界","晴天","下雨"),menu.getStringList("preferences.weather.options"));
        assertEquals(List.of("关闭","开启"),menu.getStringList("preferences.health-shadow.options"));
        assertEquals(1,PlayerSettings.defaultValue("shadow"));
        assertEquals(1,PlayerSettings.defaultValue("health-shadow"));
    }
    @Test void separateVisibility(){
        assertTrue(PlayerSettings.visible(1,false));assertFalse(PlayerSettings.visible(1,true));
        for(boolean playing:List.of(false,true)){
            assertTrue(PlayerSettings.visible(0,playing));assertFalse(PlayerSettings.visible(2,playing));
        }
    }
    @Test void swapAndMoveAccumulate(){
        int[] perm={0,1,2,3};
        String[] start={"pearls","sword","apple",null};
        String[] one={"sword","pearls","apple",null};
        String[] two={"apple",null,"sword","pearls"};
        int[] first=SlotMemory.reorder(perm,start,one);
        assertArrayEquals(new int[]{1,0,2,3},first);
        assertArrayEquals(new int[]{2,3,1,0},SlotMemory.reorder(first,one,two));
        assertArrayEquals(new int[]{0,1,2,3},perm);
    }
    @Test void lossAndLootCannotChangeKit(){
        String[] start={"pearl","sword",null};
        assertNull(SlotMemory.reorder(new int[]{0,1,2},start,new String[]{null,"sword",null}));
        assertNull(SlotMemory.reorder(new int[]{0,1,2},start,new String[]{"pearl","sword","apple"}));
    }
    @Test void repeatedItemsKeepUnchangedSlots(){
        assertArrayEquals(new int[]{0,3,2,1},SlotMemory.reorder(new int[]{0,1,2,3},
            new String[]{"pot","pot",null,null},new String[]{"pot",null,null,"pot"}));
    }
}

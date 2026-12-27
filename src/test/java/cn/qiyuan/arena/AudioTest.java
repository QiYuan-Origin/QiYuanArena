package cn.qiyuan.arena;

import java.util.List;
import net.kyori.adventure.sound.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AudioTest {
    @Test void everyDefaultCueUsesAnAudibleVanillaSoundAtNaturalPitch()throws Exception{
        var config=ConfigTest.resource("config.yml");
        for(String event:List.of("join","open","click","error","countdown","start","kill","eliminated","round-end","match-end")){
            var sound=Audio.configured(config,event);assertNotNull(sound,event);
            assertEquals("minecraft",sound.name().namespace());assertEquals(Sound.Source.MASTER,sound.source());
            assertTrue(sound.volume()>0&&sound.volume()<=1,event);assertEquals(1f,sound.pitch());
        }
    }
    @Test void explicitMuteAndDisabledCuesRemainMuted()throws Exception{
        var config=ConfigTest.resource("config.yml");config.set("sounds.enabled",false);assertNull(Audio.configured(config,"click"));
        config.set("sounds.enabled",true);config.set("sounds.click.enabled",false);assertNull(Audio.configured(config,"click"));
        config.set("sounds.click.enabled",true);config.set("sounds.click.volume",0);assertNull(Audio.configured(config,"click"));
        config.set("sounds.click.volume",0.4);config.set("sounds.click.event","");assertNull(Audio.configured(config,"click"));
    }
    @Test void missingSoundDoesNotInventAnEventAndInvalidValuesAreVisible(){
        var config=new YamlConfiguration();assertNull(Audio.configured(config,"missing"));
        config.set("sounds.click.event","Invalid Sound");assertThrows(IllegalArgumentException.class,()->Audio.configured(config,"click"));
        config.set("sounds.click.event","minecraft:ui.button.click");config.set("sounds.click.volume",Double.NaN);
        assertThrows(IllegalArgumentException.class,()->Audio.configured(config,"click"));
    }
    @Test void resultCueWinsOverMenuTransitionWithoutStackingClicks()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var click=new Audio.Feedback("click",Audio.configured(config,"click"));
        var open=new Audio.Feedback("open",Audio.configured(config,"open"));
        var error=new Audio.Feedback("error",Audio.configured(config,"error"));
        assertSame(open,Audio.prefer(click,open));assertSame(open,Audio.prefer(open,click));
        assertSame(error,Audio.prefer(open,error));assertSame(error,Audio.prefer(error,click));
        assertSame(click,Audio.prefer(click,click));
    }
    @Test void oldConfigurationGainsOpenCueWithoutOverwritingOwnerSounds()throws Exception{
        var config=new YamlConfiguration();config.set("sounds.click.volume",0.2);config.set("sounds.join.enabled",false);
        FilesConfig.merge(config,ConfigTest.resource("config.yml"));
        assertNotNull(Audio.configured(config,"open"));assertEquals(0.2f,Audio.configured(config,"click").volume());
        assertNull(Audio.configured(config,"join"));
    }
}

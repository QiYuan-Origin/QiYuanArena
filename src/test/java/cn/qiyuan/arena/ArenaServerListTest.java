package cn.qiyuan.arena;

import java.util.Objects;
import javax.imageio.ImageIO;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArenaServerListTest {
    private static final PlainTextComponentSerializer PLAIN=PlainTextComponentSerializer.plainText();
    @Test void oldConfigKeepsOwnerSettingsAndAddsBothLines() throws Exception {
        var config=new YamlConfiguration();
        config.set("config_version",8);
        config.set("lobby.standalone",true);
        config.set("server-list.icon",false);
        FilesConfig.merge(config,ConfigTest.resource("config.yml"));
        var options=Objects.requireNonNull(config.getConfigurationSection("server-list"));
        assertFalse(options.getBoolean("icon"));
        assertTrue(options.getBoolean("enabled"));
        var motd=ArenaServerList.render(options,new Text(null),c->PLAIN.serialize(c).length()*7);
        var lines=PLAIN.serialize(motd).split("\n",-1);
        assertEquals(2,lines.length);
        assertEquals("起源竞技场  |  1.21.11",lines[0].strip());
        assertEquals("普通起床 · 道具起床 · 28 张双岛地图",lines[1].strip());
        assertTrue(lines[0].indexOf('起')>lines[1].indexOf('普'));
        assertTrue(lines[1].startsWith(" "));
    }
    @Test void updatesOnlyUnchangedFactoryMotdLines() throws Exception {
        var defaults=ConfigTest.resource("config.yml");
        var old=new YamlConfiguration();
        old.set("config_version",18);
        old.set("server-list.title","&#FF80B2&l起源&#FFACCB&l竞技场 &#E879A6· &#FFE2EF1.21.11");
        FilesConfig.merge(old,defaults);
        for(String key:java.util.List.of("server-list.title","server-list.subtitle")){
            assertEquals(defaults.getString(key),old.getString(key));
            old.set(key,"自定义");
            FilesConfig.merge(old,defaults);
            assertEquals("自定义",old.getString(key));
        }
    }
    @Test void longOrCustomLinesDoNotGetExtraRowsOrNegativePadding() {
        var config=new YamlConfiguration();
        config.set("title","&d测试\r\n&f标题");
        config.set("subtitle","&a第二行");
        for(boolean center:new boolean[]{false,true}){
            config.set("center",center);
            assertEquals("测试 标题\n第二行",PLAIN.serialize(ArenaServerList.render(config,new Text(null),c->400)));
        }
    }
    @Test void bundledAxolotlEggPreservesTransparentPixelsAndNativePalette() throws Exception {
        try(var source=Objects.requireNonNull(getClass().getResourceAsStream("/server-icon.png"))){
            var icon=ImageIO.read(source);
            assertEquals(64,icon.getWidth());
            assertEquals(64,icon.getHeight());
            assertEquals(0,icon.getRGB(0,0)>>>24);
            assertEquals(0xfffbc1e3,icon.getRGB(32,28));
            assertEquals(0xffb14283,icon.getRGB(16,20));
            assertEquals(0xffe68cc1,icon.getRGB(28,48));
            for(int y=0;y<64;y++)for(int x=0;x<64;x++)
                assertEquals(icon.getRGB(x-x%4,y-y%4),icon.getRGB(x,y));
        }
    }
}

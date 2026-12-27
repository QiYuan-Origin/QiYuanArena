package cn.qiyuan.arena;

import java.util.List;
import java.util.Objects;
import java.util.Properties;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HudTest {
    @Test void locatorMatchesTeamTextWithoutDependingOnSidebar() {
        int[] palette={0xff5555,0x5555ff,0x55ff55,0xffff55,0xff55ff,0x55ffff,0xffaa00,0xffffff};
        for(int i=0;i<palette.length;i++){
            assertEquals(palette[i],Room.waypointColor(i).asRGB());
            assertEquals(Text.teamName("name",i).color().value(),Room.waypointColor(i).asRGB());
        }
        assertNull(PlayerStates.originalMarker(-1));
        assertEquals(0,PlayerStates.originalMarker(0).asRGB());
        assertEquals(0x1199ee,PlayerStates.originalMarker(0x1199ee).asRGB());
    }
    @Test void performanceValuesRespectCapsAndInvalidSamples() {
        assertEquals(java.util.Map.of("tps","&a20.00","mspt","&e45.00","ping","&c150"),Hud.performanceValues(20.5,45,150));
        assertTrue(Hud.performanceValues(Double.NaN,-1,-1).values().stream().allMatch("&7—"::equals));
    }
    @Test void studioOverridesOnlyTheProvidedHudFields() throws Exception {
        var defaults = ConfigTest.resource("config.yml");
        var overrides = new YamlConfiguration();
        overrides.createSection("pages");
        overrides.set("hud.title", "&e竞技场");
        overrides.set("hud.footer", "");
        overrides.set("hud.lobby", List.of("&7玩家 &f{player}", "&7击杀 &f{kills}"));
        overrides.set("hud.top-waiting", "&e{state} &f{time}");
        overrides.set("hud.scoreboard.team", "&7队伍 {color}{team} &f{value}");

        assertDoesNotThrow(() -> Studio.validate(overrides));
        assertEquals("&e竞技场", Hud.configuredText(overrides, defaults, "hud.title", ""));
        assertEquals("", Hud.configuredText(overrides, defaults, "hud.footer", "fallback"));
        assertEquals("&e{state} &f{time}", Hud.configuredText(overrides, defaults, "hud.top-waiting", ""));
        assertEquals(defaults.getString("hud.top"), Hud.configuredText(overrides, defaults, "hud.top", ""));
        assertEquals(defaults.getString("hud.scoreboard.map"), Hud.configuredText(overrides, defaults, "hud.scoreboard.map", ""));
        assertEquals(List.of("&7玩家 &f{player}", "&7击杀 &f{kills}"), Hud.configuredLines(overrides, defaults, "hud.lobby"));
        assertEquals(defaults.getStringList("hud.lobby"), Hud.configuredLines(null, defaults, "hud.lobby"));
    }

    @Test void studioRejectsInvalidHudBeforeApplying() {
        var overrides = new YamlConfiguration();
        overrides.createSection("pages");
        overrides.set("hud.scoreboard.prepare", "&e{time} 秒");
        assertDoesNotThrow(() -> Studio.validate(overrides));
        overrides.set("hud.scoreboard.prepare", "&e{round} 秒");
        assertThrows(IllegalArgumentException.class, () -> Studio.validate(overrides));
        overrides.set("hud.scoreboard", null);
        overrides.set("hud.unknown", "text");
        assertThrows(IllegalArgumentException.class, () -> Studio.validate(overrides));
        overrides.set("hud.unknown", null);
        overrides.set("hud.top", "第一行\n第二行");
        assertThrows(IllegalArgumentException.class, () -> Studio.validate(overrides));
        overrides.set("hud.top", "字".repeat(257));
        assertThrows(IllegalArgumentException.class, () -> Studio.validate(overrides));
        overrides.set("hud.top", null);
        overrides.set("hud.lobby", java.util.Collections.nCopies(14, "{player}"));
        assertDoesNotThrow(() -> Studio.validate(overrides));
        overrides.set("hud.lobby", java.util.Collections.nCopies(15, "{player}"));
        assertThrows(IllegalArgumentException.class, () -> Studio.validate(overrides));
    }

    @org.junit.jupiter.api.Test void playerOnlyLobby() throws Exception {
        var current=ConfigTest.resource("config.yml");
        var old=new org.bukkit.configuration.file.YamlConfiguration();
        old.set("hud.lobby",java.util.List.of("&7玩家 &f{player}","&7在线 &f{online}","&7公开房间 &f{rooms}","&e使用快捷栏选择玩法"));
        FilesConfig.merge(old,current);
        assertEquals(current.getStringList("hud.lobby"),old.getStringList("hud.lobby"));
        assertEquals("0.00",Hud.kd(0,0));assertEquals("2.00",Hud.kd(2,0));assertEquals("1.50",Hud.kd(3,2));
    }

    private static Hud.Block field(String text){return new Hud.Block('\ue101',(char)0,text);}
    private static List<String> display(List<String> values,boolean automatic){
        return Hud.layout(values.stream().map(HudTest::field).toList(),automatic)
                .stream().map(Hud.Row::value).toList();
    }
    @Test void normalSidebarAddsSpaceBeforeEveryContentLine(){
        var lines=List.of("room","state","divider","red","blue","ready","footer");
        assertEquals(List.of("","room","","state","","divider","","red","","blue","","ready","","footer"),display(lines,true));
        assertEquals(lines,display(lines,false));
    }
    @Test void eightTeamsRemainVisibleWithinFifteenEntries(){
        var lines=java.util.stream.IntStream.range(0,13).mapToObj(String::valueOf).toList();
        var spaced=display(lines,true);
        assertEquals(15,spaced.size());
        assertEquals(lines,spaced.stream().filter(i->!i.isEmpty()).toList());
    }
    @Test void fullAndEmptySidebarsStayUnchanged(){
        assertTrue(display(List.of(),true).isEmpty());
        var full=java.util.stream.IntStream.range(0,15).mapToObj(String::valueOf).toList();
        assertEquals(full,display(full,true));
    }
    @Test void crowdedSidebarKeepsTheTeamBlockTogether(){
        var lines=List.of("room","state","red","blue","green","yellow","purple","aqua","orange","white","ready","footer");
        assertEquals(List.of("","room","state","","red","blue","green","yellow","purple","aqua","orange","white","","ready","footer"),display(lines,true));
    }
    @Test void explicitBreaksPreserveWhitespaceAndDoNotAddAnotherAutomaticGap(){
        assertEquals(List.of("","a",""," b ","尾",""),Hud.splitRows("\na\r\n\r b \\n尾\n"));
        assertEquals(List.of("","地图","状态","","红队","2/2","","页脚"),
                display(List.of("地图\n状态\n","红队\\n2/2","页脚"),true));
        assertEquals(List.of("","","地图","","","状态",""),display(List.of("\n\n地图\n\n","状态\n"),false));
        assertEquals(List.of("","玩家","","击杀"),display(List.of("玩家","","击杀"),true));
    }
    @Test void splitRowsPlaceSingleIconAndFooterBackground(){
        var rows=Hud.layout(List.of(new Hud.Block('\ue104',(char)0,"地图\nR19"),
                new Hud.Block('\ue101','\ue126',"\\n红队\\n2/2"),
                new Hud.Block('\ue105','\ue12a',"官网\narena.example")),false);
        assertEquals(List.of('\ue104','\ue101','\ue101','\ue101','\ue101','\ue101','\ue105'),
                rows.stream().map(Hud.Row::background).toList());
        assertEquals(List.of('\0','\0','\0','\ue126','\0','\ue12a','\0'),rows.stream().map(Hud.Row::icon).toList());
    }
    @Test void overBudgetKeepsAllTeamsAndSummaryWithoutEditingSources(){
        var fields=new java.util.ArrayList<>(List.of("\n地图\nR19","状态\n"));
        for(int i=1;i<=8;i++)fields.add("队伍"+i+"\n2/2");
        fields.add("第2回合\n01:24");fields.add("官网\narena.example");
        var rows=display(fields,true);
        assertEquals(15,rows.size());
        assertFalse(rows.stream().anyMatch(String::isBlank));
        String visible=String.join(" ",rows);
        for(int i=1;i<=8;i++)assertTrue(visible.contains("队伍"+i+" 2/2"));
        assertTrue(visible.endsWith("第2回合 01:24 官网 arena.example"));
        assertEquals("官网\narena.example",fields.getLast());
    }
    @Test void studioMultilineCanRoundTripThroughYamlAndOverrideTheSpacingFlag() throws Exception {
        var defaults=ConfigTest.resource("config.yml");
        var studio=new YamlConfiguration();
        studio.createSection("pages");
        assertTrue(Hud.spacious(studio,defaults));
        studio.set("hud.spacious",false);
        studio.set("hud.lobby",List.of("","{player}","","{kd}",""));
        studio.set("hud.scoreboard.round","\n第 {round} 回合\n\n&7已进行 &e{time}\n");
        studio.set("hud.footer","官网\\narena.example");
        var loaded=new YamlConfiguration();
        loaded.loadFromString(studio.saveToString());
        Studio.validate(loaded);
        assertFalse(Hud.spacious(loaded,defaults));
        assertEquals(studio.getStringList("hud.lobby"),loaded.getStringList("hud.lobby"));
        assertEquals(List.of("","第 {round} 回合","","&7已进行 &e{time}",""),
                Hud.splitRows(Hud.configuredText(loaded,defaults,"hud.scoreboard.round","")));
        assertEquals(List.of("官网","arena.example"),Hud.splitRows(loaded.getString("hud.footer","")));
        defaults.set("hud.spacious",false);
        loaded.set("hud.spacious",true);
        assertTrue(Hud.spacious(loaded,defaults));
        assertFalse(Hud.spacious(null,defaults));
    }
    @Test void multilineDoesNotBypassStudioConstraints(){
        var studio=new YamlConfiguration();
        studio.createSection("pages");
        for(String path:List.of("hud.title","hud.top","hud.top-waiting")){
            studio.set(path,"第一行\n第二行");
            assertThrows(IllegalArgumentException.class,()->Studio.validate(studio));
            studio.set(path,null);
        }
        studio.set("hud.spacious","false");
        assertThrows(IllegalArgumentException.class,()->Studio.validate(studio));
        studio.set("hud.spacious",false);
        for(String invalid:List.of("正常\n{unknown}","a\n\tb","行\n".repeat(15),"字".repeat(257)+"\n正常")){
            studio.set("hud.scoreboard.map",invalid);
            assertThrows(IllegalArgumentException.class,()->Studio.validate(studio));
        }
        studio.set("hud.scoreboard.map","字".repeat(256)+"\n"+"字".repeat(256));
        assertDoesNotThrow(()->Studio.validate(studio));
    }
    @Test void explicitIconsKeepTheirFontWhileTextAndSpacesUseTextFont(){
        Key hud=Key.key("arena:hud"),text=Key.key("arena:text");
        Component icon=Component.text("\ue126").font(hud);
        Component input=Component.empty().children(List.of(icon,Component.text(" "),Component.text("红队 1/1")));
        Component output=Hud.textFont(input,text);
        assertEquals(hud,output.children().get(0).font());
        assertEquals(text,output.children().get(1).font());
        assertEquals(text,output.children().get(2).font());
        assertNull(input.font());
    }
    @Test void titleMiddleDotUsesTheMeasuredAdvance()throws Exception{
        var widths=new Properties();
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream("/font-widths.properties"))){widths.load(in);}
        assertEquals("2",widths.getProperty("b7"));
    }
    @Test void bossPanelCentersTheIconAndTextWithSymmetricVerticalPadding()throws Exception{
        com.google.gson.JsonObject font;
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream("/hud-pack/assets/arena/font/hud.json"));
            var reader=new java.io.InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8)){
            font=com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
        }
        int checked=0;
        for(var entry:font.getAsJsonArray("providers")){
            var provider=entry.getAsJsonObject();
            if(!provider.has("file")||!provider.get("file").getAsString().startsWith("arena:font/hud/top_"))continue;
            assertEquals(11,provider.get("height").getAsInt());
            assertEquals(9,provider.get("ascent").getAsInt());
            String resource="/hud-pack/assets/arena/textures/"+provider.get("file").getAsString().substring(6);
            try(var in=Objects.requireNonNull(getClass().getResourceAsStream(resource))){
                var image=javax.imageio.ImageIO.read(in);
                assertEquals(8,image.getWidth());
                assertEquals(11,image.getHeight());
                for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++)
                    assertEquals(image.getRGB(x,y),image.getRGB(x,image.getHeight()-1-y));
            }
            checked++;
        }
        assertEquals(3,checked);
    }
    @Test void pauseArtworkFitsTheAtlasAndRejoinsWithoutGaps()throws Exception{
        var path="/hud-pack/assets/";
        var font=com.google.gson.JsonParser.parseString(resourceText(path+"minecraft/font/default.json")).getAsJsonObject().getAsJsonArray("providers");
        var bitmap=font.get(0).getAsJsonObject();
        String glyphs=bitmap.getAsJsonArray("chars").get(0).getAsString();
        assertEquals(4,glyphs.length());
        assertEquals(42,bitmap.get("height").getAsInt());
        assertEquals(1,bitmap.get("ascent").getAsInt()); // 24 GUI pixels lower, centered in the pause header.
        var spaces=font.get(1).getAsJsonObject().getAsJsonObject("advances");
        assertEquals(-1,spaces.get("\uea66").getAsInt());
        var joined=new StringBuilder();
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream(path+"arena/textures/font/brand/wordmark.png"))){
            var image=javax.imageio.ImageIO.read(in);
            assertEquals(768,image.getWidth());
            assertEquals(252,image.getHeight());
            int tile=image.getWidth()/glyphs.length();
            assertTrue(tile<=256 && image.getHeight()<=256);
            for(int n=0;n<glyphs.length();n++){
                int right=(n+1)*tile-1;
                assertTrue(java.util.stream.IntStream.range(0,image.getHeight()).anyMatch(y->(image.getRGB(right,y)>>>24)>0));
                joined.append(glyphs.charAt(n)).append('\uea66');
            }
        }
        for(String locale:List.of("en_us","zh_cn","zh_tw","zh_hk")){
            var lang=com.google.gson.JsonParser.parseString(resourceText(path+"minecraft/lang/"+locale+".json")).getAsJsonObject();
            assertEquals(joined.toString(),lang.get("menu.game").getAsString());
        }
        assertTrue(resourceText("/hud-pack-files.txt").lines().anyMatch("assets/minecraft/shaders/core/rendertype_text.fsh"::equals));
    }
    @Test void footerRetainsFineStrokesAndMeasuredAdvance()throws Exception{
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream("/hud-pack/assets/arena/textures/font/brand/mark.png"))){
            var image=javax.imageio.ImageIO.read(in);
            assertEquals(66,image.getHeight());
            assertEquals(12,Math.round(image.getWidth()*11f/image.getHeight())+1);
            long alpha=0;
            for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++)alpha+=image.getRGB(x,y)>>>24;
            double coverage=alpha/(255d*image.getWidth()*image.getHeight());
            assertTrue(coverage>0.12&&coverage<0.29,"mark coverage "+coverage);
        }
    }
    private String resourceText(String file)throws Exception{
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream(file))){
            return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    @Test void oldConfigReceivesLobbyAndSoundsWithoutReplacingOwnerValues()throws Exception{
        var owner=new org.bukkit.configuration.file.YamlConfiguration();
        owner.set("sounds.enabled",false);owner.set("sounds.click.volume",0.2);owner.set("hud.title","自定义标题");
        FilesConfig.merge(owner,ConfigTest.resource("config.yml"));
        assertFalse(owner.getBoolean("sounds.enabled"));
        assertEquals(0.2,owner.getDouble("sounds.click.volume"));
        assertEquals("自定义标题",owner.getString("hud.title"));
        assertEquals(4,owner.getStringList("hud.lobby").size());
        assertEquals("&7开始倒计时 &e{time}",owner.getString("hud.scoreboard.prepare"));
        assertEquals("minecraft:ui.button.click",owner.getString("sounds.click.event"));
    }
}

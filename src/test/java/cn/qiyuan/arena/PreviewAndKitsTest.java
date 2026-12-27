package cn.qiyuan.arena;

import java.util.*;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreviewAndKitsTest {
    @Test void legacyMaceUpgradeOnlyTouchesTheStockKit() throws Exception {
        var defaults=ConfigTest.resource("kits.yml");
        String path="kits.mace.items";
        var gear=defaults.getMapList(path);
        assertTrue(gear.stream().anyMatch(i->"DIAMOND_AXE".equals(i.get("material"))));
        assertTrue(gear.stream().anyMatch(i->"SHIELD".equals(i.get("material"))));
        assertEquals(gear.size(),gear.stream().map(i->i.get("slot")).distinct().count());
        var old=gear.stream().filter(i->!List.of(9,11).contains(i.get("slot"))).toList();
        for(int mode=0;mode<4;mode++){
            var owner=new org.bukkit.configuration.file.YamlConfiguration();
            owner.set("config_version",9);
            if(mode!=3)owner.set(path,mode==1?old.subList(1,old.size()):old);
            if(mode==2)owner.set("admin-overrides.mace.9","empty");
            var before=owner.getList(path);
            FilesConfig.mergeCatalog(owner,defaults,"kits");
            assertEquals(mode==0?gear:before,owner.getList(path));
            FilesConfig.mergeCatalog(owner,defaults,"kits");
            assertEquals(mode==0?gear:before,owner.getList(path));
        }
    }
    @Test void everyPublishedImageHasDistinctGlyphsAndFallback() throws Exception {
        var icons=Objects.requireNonNull(ConfigTest.resource("menus/main.yml").getConfigurationSection("party-ui.map-icons"));
        var ids=icons.getKeys(false);
        assertEquals(139,ids.size());
        assertEquals(Objects.requireNonNull(ConfigTest.resource("maps.yml").getConfigurationSection("maps")).getKeys(false),ids);
        var manifest=new HashSet<String>();
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream("/hud-pack-files.txt"))){
            new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines()
                    .filter(path->path.startsWith("assets/arena/textures/font/maps/"))
                    .forEach(path->assertTrue(manifest.add(path),path));
        }
        var glyphs=new HashSet<String>();
        var lore=List.<Component>of(Component.text("点击选择地图"));
        for(String id:ids){
            assertNotNull(org.bukkit.Material.matchMaterial(icons.getString(id,"")),id);
            var entry=new MapPreviews.Entry(id,lore);
            assertEquals(lore,entry.lines(false));
            var lines=entry.lines(true);
            assertEquals(9,lines.size());
            assertEquals(Collections.nCopies(7,Component.empty()),lines.subList(1,8));
            assertEquals(lore.getFirst(),lines.getLast());
            assertEquals("arena:maps",Objects.requireNonNull(lines.getFirst().style().font()).asString());
            assertTrue(glyphs.add(((TextComponent)lines.getFirst()).content()));
            String path="assets/arena/textures/font/maps/"+id+".png";
            assertTrue(manifest.remove(path),id);
            try(var in=Objects.requireNonNull(getClass().getResourceAsStream("/hud-pack/"+path))){
                var img=ImageIO.read(in);
                assertEquals(252,img.getWidth());assertEquals(140,img.getHeight());
            }
        }
        assertTrue(manifest.isEmpty(),manifest::toString);
        assertEquals(lore,new MapPreviews.Entry("owner-map",lore).lines(true));
    }

    @Test void mapFontSpacingAndUpgrade() throws Exception {
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream("/hud-pack/assets/arena/font/maps.json"))){
            var providers=com.google.gson.JsonParser.parseString(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("providers");
            assertEquals(140,providers.size());
            var used=new HashSet<Integer>();
            assertEquals(-1,providers.get(0).getAsJsonObject().getAsJsonObject("advances").get("\ue000").getAsInt());
            used.add(0xe000);
            for(var row:providers){
                var metric=row.getAsJsonObject();
                if(!metric.has("height"))continue;
                assertEquals(4,metric.get("ascent").getAsInt());
                assertEquals(70,metric.get("height").getAsInt());
                String chars=metric.getAsJsonArray("chars").get(0).getAsString();
                assertEquals(6,chars.length());
                chars.codePoints().forEach(code->assertTrue(used.add(code),metric.get("file").getAsString()));
            }
        }
        try(var in=Objects.requireNonNull(getClass().getResourceAsStream("/hud-pack-previous.json"))){
            var previous=com.google.gson.JsonParser.parseString(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("assets/arena/font/maps.json");
            assertTrue(previous.asList().stream().anyMatch(hash->hash.getAsString().equals(
                    "6ebaee903f3326c3346794329c9e7a708a838d6932856cd22d81b621584a2507")));
        }
    }
    @Test void oldFlashNameUpgradesAndCustomNameSurvives() throws Exception {
        var defaults=ConfigTest.resource("flash.yml");
        assertEquals(Set.copyOf(FlashRules.LOADOUTS),defaults.getConfigurationSection("loadouts").getKeys(false));
        var owner=new org.bukkit.configuration.file.YamlConfiguration();
        owner.set("loadouts.standard.name","闪光剑斧");
        owner.set("loadouts.arsenal.name","旧弩战");
        owner.set("loadouts.mace.name","旧核心");
        owner.set("mace.level",7);
        FilesConfig.merge(owner,defaults);
        assertEquals("闪光风弹盾牌重锤",owner.getString("loadouts.standard.name"));
        assertFalse(owner.contains("loadouts.arsenal"));
        assertFalse(owner.contains("loadouts.mace"));
        assertEquals(7,owner.getInt("mace.level"));
        owner.set("loadouts.standard.name","服主名称");
        FilesConfig.merge(owner,defaults);
        assertEquals("服主名称",owner.getString("loadouts.standard.name"));
    }

    @Test void retiredFlashControlsAndLegacyPresetReferencesAreMigrated() throws Exception {
        var menus=ConfigTest.resource("menus/main.yml");
        assertEquals(Set.copyOf(FlashRules.LOADOUTS),menus.getConfigurationSection("arena.flash-options").getKeys(false));
        assertFalse(ConfigTest.resource("menus/studio.yml").contains("pages.flash-loadouts.slots.12"));
        assertFalse(ConfigTest.resource("menus/studio.yml").contains("pages.flash-loadouts.slots.14"));
        menus.set("arena.flash-options.standard.slot",16);
        menus.set("arena.flash-options.arsenal.slot",12);
        menus.set("arena.flash-options.mace.slot",14);
        menus.set("party-ui.flash.arsenal",List.of("旧弩战提示"));
        FilesConfig.merge(menus,ConfigTest.resource("menus/main.yml"));
        assertEquals(Set.copyOf(FlashRules.LOADOUTS),menus.getConfigurationSection("arena.flash-options").getKeys(false));
        assertFalse(menus.contains("party-ui.flash.arsenal"));
        assertEquals(16,menus.getInt("arena.flash-options.standard.slot"));

        var presets=ConfigTest.resource("presets.yml");
        presets.set("presets.owner.duel","FLASH");
        presets.set("presets.owner.flash-loadout","arsenal");
        presets.set("presets.owner.map","owner-map");
        FilesConfig.mergeCatalog(presets,ConfigTest.resource("presets.yml"),"presets");
        assertEquals("standard",presets.getString("presets.owner.flash-loadout"));
        assertEquals("owner-map",presets.getString("presets.owner.map"));

        var kits=ConfigTest.resource("kits.yml");
        kits.set("admin-overrides.flash-arsenal.0","empty");
        kits.set("admin-overrides.flash-mace.0","empty");
        kits.set("admin-overrides.flash.0","empty");
        FilesConfig.mergeCatalog(kits,ConfigTest.resource("kits.yml"),"kits");
        assertFalse(kits.contains("admin-overrides.flash-arsenal"));
        assertFalse(kits.contains("admin-overrides.flash-mace"));
        assertEquals("empty",kits.getString("admin-overrides.flash.0"));
        assertTrue(kits.isList("kits.mace.items"));
    }

    private Map<Integer,KitItems.Spec> kit(String key)throws Exception{
        return ConfigTest.resource("kits.yml").getMapList("kits."+key+".items").stream()
            .map(v->KitItems.parse(v,0)).collect(Collectors.toMap(KitItems.Spec::slot,v->v));
    }

    @Test void mapSizeAndStudioAliases() throws Exception {
        var config=ConfigTest.resource("config.yml");
        assertEquals("直径 49 格",ArenaLobby.dimensions(config.getConfigurationSection("duels.boundaries.r06"),"?"));
        assertEquals("128 × 128",ArenaLobby.dimensions(config.getConfigurationSection("duels.boundaries.c01"),"?"));
        var page=new Menus.Page(UUID.randomUUID(),"arena-settings");
        page.mapName="R28 · 长夜临光";page.mapSize="直径 48 格";
        for(String line:List.of("{map} / {map_size}","{???} / {??}"))
            assertEquals("R28 · 长夜临光 / 直径 48 格",Studio.mapText(line,page));
    }
    @Test void exactPresetContents()throws Exception{
        var spear=kit("spearmace");
        assertEquals(40,spear.size());assertFalse(spear.containsKey(27));
        assertEquals("NETHERITE_SPEAR",spear.get(4).material().name());
        assertEquals(3,spear.get(4).enchantments().get(org.bukkit.NamespacedKey.minecraft("lunge")));
        for(int n:new int[]{9,10,11,12,13,28,29,30,31,32,33,34})assertEquals("STRONG_STRENGTH",spear.get(n).potion().name());
        for(int n:new int[]{14,15,19,20,21,22,23,24,25})assertEquals("STRONG_SWIFTNESS",spear.get(n).potion().name());
        assertEquals(21,spear.values().stream().filter(i->i.potion()!=null).count());
        var cart=kit("cart");
        assertEquals(41,cart.size());
        assertEquals(12,cart.values().stream().filter(i->i.material().name().equals("TNT_MINECART")).count());
        for(int n:new int[]{19,28})assertEquals("SHULKER_BOX",cart.get(n).material().name());
        assertEquals(64,cart.get(7).amount());assertEquals("RAIL",cart.get(7).material().name());
    }

    @Test void privateDuelsAndMonsterMatchesCanLockMaps(){
        for(String map:List.of("R19","M01","C04","OW-64-PLAINS")){
            assertEquals("",MatchFlow.requestedMap(0,map));
            assertEquals("",MatchFlow.requestedMap(3,map));
            for(int mode:new int[]{1,2,4})
                assertEquals(map.toLowerCase(java.util.Locale.ROOT),MatchFlow.requestedMap(mode,map));
        }
        for(int mode=0;mode<=4;mode++)assertEquals("",MatchFlow.requestedMap(mode,"random"));
    }
    @Test void rotateOnlyRandomRoundsAndKeepFrozenRules()throws Exception{
        var r=new Room("test",java.util.UUID.randomUUID(),true,ConfigTest.resource("config.yml"));
        r.matchMode=1;r.matchKey="spearmace";r.map="m02";r.roundsToWin=5;r.roundSeconds=777;
        var pool=List.of("m01","m02","m04");
        MatchFlow.rotateRound(r,pool);assertEquals("m02",r.map);
        r.anyMap=true;
        for(int n=0;n<100;n++){
            String previous=r.map;MatchFlow.rotateRound(r,pool);
            assertNotEquals(previous,r.map);assertTrue(pool.contains(r.map));assertEquals("mace_"+r.map,r.preset);
            assertEquals(5,r.roundsToWin);assertEquals(777,r.roundSeconds);
        }
        MatchFlow.rotateRound(r,List.of("m04"));MatchFlow.rotateRound(r,List.of("m04"));assertEquals("m04",r.map);
        assertThrows(IllegalArgumentException.class,()->MatchFlow.rotateRound(r,List.of()));
    }
    @Test void sharedWorldPoolsKeepSeparateQueues()throws Exception{
        for(var kit:List.of("cart","spearmace")){
            var config=ConfigTest.resource("config.yml");
            var room=new Room("test",UUID.randomUUID(),false,config);
            room.matchMode=0;room.matchKey=kit;room.teamSize=1;
            boolean build=kit.equals("cart");
            MatchFlow.assignMap(room,build?"c02":"m02",config,ConfigTest.resource("presets.yml"));
            assertEquals(build,room.build);
            assertEquals(build?Games.LargeMode.CRYSTAL:Games.LargeMode.MACE,Games.largeMode(room));
            assertFalse(MatchFlow.accepts(room,0,build?"vanilla":"mace"));
        }
    }
}

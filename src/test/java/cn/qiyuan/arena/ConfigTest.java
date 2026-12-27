package cn.qiyuan.arena;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConfigTest {
    @Test void bundledLobbyDoesNotTakeOverExistingServers()throws Exception{
        var defaults=resource("config.yml");
        assertTrue(defaults.isBoolean("lobby.standalone"));
        assertFalse(defaults.getBoolean("lobby.standalone"));
        var owner=new YamlConfiguration();
        owner.set("lobby.standalone",true);
        FilesConfig.merge(owner,defaults);
        assertTrue(owner.getBoolean("lobby.standalone"));
        assertEquals(12.5,owner.getDouble("lobby.spawn.z"));
        assertTrue(owner.contains("pvp.start-saturation"));
        assertTrue(owner.contains("pvp.player-drop-chance"));
    }
    @Test void catalogAddsWholeNewRecordsAndPreservesExistingOnes()throws Exception{
        for(String kind:java.util.List.of("maps","kits","presets")){
            var defaults=resource(kind+".yml");
            var owner=new YamlConfiguration();
            var keys=new java.util.ArrayList<>(Objects.requireNonNull(defaults.getConfigurationSection(kind)).getKeys(false));
            String first=kind+"."+keys.getFirst(),second=kind+"."+keys.getLast();
            owner.set("config_version",1);
            owner.set(first+".custom","original");
            FilesConfig.mergeCatalog(owner,defaults,kind);
            assertEquals(java.util.Set.of("custom"),Objects.requireNonNull(owner.getConfigurationSection(first)).getKeys(true));
            assertEquals("original",owner.getString(first+".custom"));
            assertTrue(owner.isConfigurationSection(second));
            assertEquals(Objects.requireNonNull(defaults.getConfigurationSection(second)).getKeys(true),
                Objects.requireNonNull(owner.getConfigurationSection(second)).getKeys(true));
            owner.set(second,null);
            FilesConfig.mergeCatalog(owner,defaults,kind);
            assertFalse(owner.contains(second));
        }
    }
    static YamlConfiguration resource(String name)throws Exception{
        var y=new YamlConfiguration();try(var in=Objects.requireNonNull(ConfigTest.class.getResourceAsStream("/"+name))){y.load(new InputStreamReader(in,StandardCharsets.UTF_8));}return y;
    }
    @Test void defaultsHaveLegalGeometryAndLimits()throws Exception{assertDoesNotThrow(()->FilesConfig.validate(resource("config.yml"),resource("menus/main.yml")));}
    @Test void rejectsOverlappingButtons()throws Exception{var menu=resource("menus/main.yml");menu.set("buttons.quick.slot",menu.getInt("buttons.list.slot"));assertThrows(IllegalArgumentException.class,()->FilesConfig.validate(resource("config.yml"),menu));}
    @Test void hotbarSlotsAreUniqueAndLimitedToNine()throws Exception{var y=resource("hotbar.yml");assertDoesNotThrow(()->FilesConfig.validateHotbar(y));y.set("lobby.quick.slot",y.getInt("lobby.browse.slot"));assertThrows(IllegalArgumentException.class,()->FilesConfig.validateHotbar(y));var invalid=resource("hotbar.yml");invalid.set("waiting.leave.slot",9);assertThrows(IllegalArgumentException.class,()->FilesConfig.validateHotbar(invalid));}
    @Test void obsoletePartyControlsDoNotHideCurrentActionsOrChangeTheOwnerFile()throws Exception{
        var defaults=resource("hotbar.yml");
        var owner=resource("hotbar.yml");
        int slot=defaults.getInt("party.monsters.slot",-1);
        assertTrue(slot>=0&&slot<9);
        owner.set("party.monsters",null);
        owner.set("party.retired.slot",slot);
        owner.set("party.retired.material","STONE");
        owner.set("party.retired.name","保留的旧入口");
        owner.set("party.invite.name","自定义组队");
        FilesConfig.merge(owner,defaults);
        String original=owner.saveToString();
        var display=FilesConfig.hotbarView(owner,defaults);
        assertFalse(display.contains("party.retired"));
        assertEquals(slot,display.getInt("party.monsters.slot",-1));
        assertEquals("自定义组队",display.getString("party.invite.name"));
        assertDoesNotThrow(()->FilesConfig.validateHotbar(display));
        assertEquals("保留的旧入口",owner.getString("party.retired.name"));
        assertEquals(original,owner.saveToString());
    }
    @Test void rejectsInvalidTeamCount()throws Exception{var config=resource("config.yml");config.set("defaults.teams",9);assertThrows(IllegalArgumentException.class,()->FilesConfig.validate(config,resource("menus/main.yml")));}
    @Test void rejectsUnknownHealthDisplayKit()throws Exception{var config=resource("config.yml");config.set("duels.health-display.disabled-kits",java.util.List.of("not-a-kit"));assertThrows(IllegalArgumentException.class,()->FilesConfig.validate(config,resource("menus/main.yml")));}
    @Test void migrationKeepsOwnerSettingsAndAddsNewKeys()throws Exception{
        var owner=new YamlConfiguration();owner.set("prefix","custom");owner.set("defaults.teams",4);owner.set("config_version",0);
        FilesConfig.merge(owner,resource("config.yml"));assertEquals("custom",owner.getString("prefix"));assertEquals(4,owner.getInt("defaults.teams"));assertTrue(owner.contains("hud.text-font"));assertEquals(22,owner.getInt("config_version"));
    }
    @Test void migrationPreservesExplicitFalseAndEmptyValues()throws Exception{
        var owner=new YamlConfiguration();owner.set("resource-pack.enabled",false);owner.set("prefix","");FilesConfig.merge(owner,resource("config.yml"));assertFalse(owner.getBoolean("resource-pack.enabled"));assertEquals("",owner.getString("prefix"));
    }
    @Test void resourceVersionKeysSurviveBukkitPathParsing()throws Exception{
        var y=resource("config.yml");assertEquals(java.util.List.of(75,0),Objects.requireNonNull(y.getConfigurationSection("resource-pack.versions")).getValues(false).get("1.21.11".replace('.','_')));
    }
    @Test void packMetadataIsDeterministic(){assertEquals(0,PackPublisher.entry("pack.mcmeta").getTime());}
    @Test void oldHelpReceivesDuelCommandsWithoutLosingCustomText()throws Exception{
        var owner=new YamlConfiguration();owner.set("config_version",1);owner.set("help-player",java.util.List.of("服主自定义帮助"));
        FilesConfig.merge(owner,resource("messages.yml"));
        var help=owner.getStringList("help-player");assertEquals("服主自定义帮助",help.getFirst());
        assertEquals(2,help.size());assertFalse(help.stream().anyMatch(line->line.contains("/artifact ")));
        assertTrue(help.stream().anyMatch(line->line.contains("spearmace|cart")));
        assertFalse(help.stream().anyMatch(line->line.contains("/arena loadout ")));
        FilesConfig.merge(owner,resource("messages.yml"));assertEquals(help,owner.getStringList("help-player"));
    }
    @Test void permissionsDeclarePublicDuelModes()throws Exception{
        for(String file:List.of("plugin.yml","paper-plugin.yml")){
            var descriptor=resource(file);
            for(String key:List.of("arena.duel.sword","arena.duel.flash","arena.duel.rogue-draft","arena.duel.kakeng","arena.duel.legacy","arena.duel.bedwars"))assertTrue(descriptor.contains("permissions."+key),key);
            assertFalse(descriptor.contains("commands.artifact"));
            assertFalse(descriptor.contains("permissions.arena.duel.hoplite"));
        }
    }
    @Test void retiredModeDoesNotResurfaceOnAnExistingInstall()throws Exception{
        var config=resource("config.yml");
        config.set("duels.kit-rounds-to-win.hop",0);
        config.set("duels.kit-rounds-to-win.sword",8);
        config.set("duels.health-display.disabled-kits",List.of("axe","Hoplite","hop","sword"));
        FilesConfig.merge(config,resource("config.yml"));
        assertFalse(config.contains("duels.kit-rounds-to-win.hop"));
        assertEquals(8,config.getInt("duels.kit-rounds-to-win.sword"));
        assertEquals(List.of("axe","sword"),config.getStringList("duels.health-display.disabled-kits"));

        var menus=resource("menus/main.yml");
        menus.set("buttons.duel-hoplite.slot",menus.getInt("buttons.list.slot"));
        menus.set("layout.room-artifact",menus.getInt("layout.room-ready"));
        menus.set("arena.kits.hop.name","神器");
        menus.set("arena.buttons.special.lore",List.of("&7闪光、Hoplite","服主说明"));
        menus.set("buttons.admin-kit-special.lore",List.of("&7Hoplite 神器、Flash 闪光、1.8 PvP 与肉鸽","服主说明"));
        FilesConfig.merge(menus,resource("menus/main.yml"));
        for(String key:List.of("buttons.duel-hoplite","layout.room-artifact","arena.kits.hop"))
            assertFalse(menus.contains(key),key);
        assertEquals(List.of("&7闪光、1.8 PvP、肉鸽","服主说明"),menus.getStringList("arena.buttons.special.lore"));
        assertEquals(List.of("&7Flash 闪光、1.8 PvP 与肉鸽","服主说明"),menus.getStringList("buttons.admin-kit-special.lore"));
        assertDoesNotThrow(()->FilesConfig.validate(config,menus));

        var layouts=resource("menus/layouts.yml");
        layouts.set("kits.hop.slot",21);
        layouts.set("kits.sword.slot",21);
        FilesConfig.merge(layouts,resource("menus/layouts.yml"));
        assertFalse(layouts.contains("kits.hop"));
        assertEquals(21,layouts.getInt("kits.sword.slot"));
    }
    @Test void removeRetiredHelpKeepsTranslationsAndOrderAcrossReloads()throws Exception{
        var messages=resource("messages.yml");
        messages.set("hoplite.roulette.result","old");
        messages.set("duel-artifact-selected","old");
        messages.set("phrases.pd4b6e05bc1.text","old");
        messages.set("phrases.pd697e0569d.source","请选择剑斗、神器决斗或闪光决斗。");
        messages.set("phrases.pd697e0569d.text","服主自定义提示");
        messages.set("pack-prompt","&f加载 Arena 战斗信息栏与神器材质");
        messages.set("arena-duel-usage","/arena duel hoplite|flash|mace 服主说明");
        messages.set("help-player",List.of("服主帮助","&b/quick sword|hoplite|flash &7自定义","&b/artifact [神器ID] &7选择",
                "&7/arena artifact <ID>","/quick hop","/quick hopper","&b/pack 加载贴图"));
        var defaults=resource("messages.yml");
        for(int i=0;i<2;i++){
            FilesConfig.merge(messages,defaults);
            assertEquals(List.of("服主帮助","&b/quick sword|flash &7自定义","/quick hopper","&b/pack 加载贴图"),messages.getStringList("help-player"));
            assertEquals("/arena duel flash|mace 服主说明",messages.getString("arena-duel-usage"));
            assertEquals(defaults.getString("pack-prompt"),messages.getString("pack-prompt"));
            assertEquals("服主自定义提示",messages.getString("phrases.pd697e0569d.text"));
            assertEquals(defaults.getString("phrases.pd697e0569d.source"),messages.getString("phrases.pd697e0569d.source"));
            for(String key:List.of("hoplite","duel-artifact-selected","phrases.pd4b6e05bc1"))assertFalse(messages.contains(key));
        }
    }
    @Test void olderStudioDraftCannotRestoreRetiredPagesOrClicks()throws Exception{
        var studio=resource("menus/studio.yml");
        var pages=List.of("kit-hop","kit-hoplite","artifacts","artifacts-p3","hoplite-souls");
        for(String page:pages)studio.set("pages."+page+".size",0);
        studio.set("pages.arena-special.slots.11.name","神器");
        studio.set("pages.arena-special.slots.13.left","slot:11");
        studio.set("pages.arena-special.slots.13.right","arena-main");
        studio.set("pages.arena-special.slots.13.shiftLeft","artifacts");
        studio.set("pages.arena-special.slots.13.name","服主保留项");
        studio.set("pages.main.slots.23.name","队伍");
        studio.set("pages.layout-choose.slots.21.model","minecraft:pufferfish_bucket");
        var order=studio.getIntegerList("pages.layout-choose.order");
        FilesConfig.removeRetiredStudio(studio);
        FilesConfig.removeRetiredStudio(studio);
        for(String page:pages)assertFalse(studio.contains("pages."+page),page);
        assertFalse(studio.contains("pages.layout-choose.slots.21"));
        assertFalse(studio.contains("pages.arena-special.slots.11"));
        assertEquals("none",studio.getString("pages.arena-special.slots.13.left"));
        assertEquals("none",studio.getString("pages.arena-special.slots.13.shiftLeft"));
        assertEquals("arena-main",studio.getString("pages.arena-special.slots.13.right"));
        assertEquals("服主保留项",studio.getString("pages.arena-special.slots.13.name"));
        assertEquals("队伍",studio.getString("pages.main.slots.23.name"));
        assertEquals(order,studio.getIntegerList("pages.layout-choose.order"));
        assertDoesNotThrow(()->Studio.validate(studio));
    }
    @Test void rejectsDuelButtonCollidingWithClose()throws Exception{
        var menu=resource("menus/main.yml");menu.set("buttons.duel-sword.slot",menu.getInt("layout.main-size")-5);assertThrows(IllegalArgumentException.class,()->FilesConfig.validate(resource("config.yml"),menu));
    }
    @Test void duelSelectorsCannotReplaceRoomNavigation()throws Exception{
        var roomMenu=resource("menus/main.yml");roomMenu.set("layout.room-loadout",roomMenu.getInt("layout.room-ready"));assertThrows(IllegalArgumentException.class,()->FilesConfig.validate(resource("config.yml"),roomMenu));
        var menu=resource("menus/main.yml");menu.set("layout.settings.flash-loadout",menu.getInt("layout.settings.mode"));
        assertThrows(IllegalArgumentException.class,()->FilesConfig.validate(resource("config.yml"),menu));
    }
}

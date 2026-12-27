package cn.qiyuan.arena;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static cn.qiyuan.arena.ConfigTest.resource;
import static org.junit.jupiter.api.Assertions.*;

class ArenaMenuResourcesTest {
    @Test void specialModesUseDistinctEquipmentSlots() throws Exception {
        var menu=ConfigTest.resource("menus/main.yml");
        var slots=new java.util.HashSet<Integer>();
        for(String id:FlashRules.LOADOUTS){
            int n=menu.getInt("arena.flash-options."+id+".slot");
            assertTrue(n>=0&&n<27&&n!=22&&slots.add(n));
        }
        assertEquals(13,menu.getInt("arena.kits.rogue-draft.slot"));
    }

    private static final String MAIN = "menus/main.yml";
    private static final Map<String, Integer> OLD_SLOTS = Map.of(
        "list", 10, "quick", 12, "create", 14, "private", 16,
        "duel-sword", 19, "duel-flash", 25);
    private static final List<String> MODES = List.of("mace", "crystal");

    @Test void automaticFootersMatchOnlyTemplatesWithAnExistingFrame() {
        for(String id:List.of("party-players","admin-kit-categories","admin-kits","admin-kits-special",
                "ammo","box","arena-settings-team","main","party-empty","custom-page")){
            int end=id.equals("box")?36:54;
            for(int slot=end-9;slot<end;slot++)assertFalse(Menus.nativeFooter(id,slot),id+" "+slot);
        }
        for(String id:List.of("editor","layout-edit","free-kit-editor","maps","rooms","settings"))
            assertTrue(Menus.nativeFooter(id,53),id);
        assertTrue(Menus.nativeFooter("catalog",45));
        assertFalse(Menus.nativeFooter("catalog",53));
    }

    @Test void duelKitSelectionHasAnExplicitBottomRightSendControl() throws Exception {
        var defaults=resource(MAIN);
        assertEquals(53,defaults.getInt("arena.slots.duel-send"));
        assertEquals(49,defaults.getInt("arena.slots.start"));
        assertEquals("LIME_DYE",defaults.getString("arena.buttons.duel-send.material"));
        assertTrue(defaults.getString("arena.buttons.duel-send.name","").contains("发送 Duel"));
        assertTrue(defaults.getStringList("arena.buttons.duel-send.lore").stream()
                .anyMatch(line->line.contains("点击发送 Duel 邀请")));
        assertTrue(defaults.getInt("config_version")>=36);
        var owner=new YamlConfiguration();
        owner.set("config_version",35);
        owner.set("arena.slots.start",48);
        FilesConfig.merge(owner,defaults);
        assertEquals(48,owner.getInt("arena.slots.start"));
        assertEquals(53,owner.getInt("arena.slots.duel-send"));
        owner.set("arena.modes.duel.lore","选择在线玩家，发送 Duel 邀请");
        FilesConfig.merge(owner,defaults);
        assertEquals(defaults.getString("arena.modes.duel.lore"),owner.getString("arena.modes.duel.lore"));
        owner.set("arena.modes.duel.lore","服主的对决说明");
        FilesConfig.merge(owner,defaults);
        assertEquals("服主的对决说明",owner.getString("arena.modes.duel.lore"));
        var messages=resource("messages.yml");
        var old=new YamlConfiguration();
        old.set("help-challenge","&b/duel <玩家> [Kit] [先赢局数] &7发起对决，&b/duel <玩家> settings &7调整规则");
        FilesConfig.merge(old,messages);
        assertEquals(messages.getString("help-challenge"),old.getString("help-challenge"));
        old.set("help-challenge","自定指令用法");
        FilesConfig.merge(old,messages);
        assertEquals("自定指令用法",old.getString("help-challenge"));
    }

    @Test void queueIconsDoNotRepeatTheSeparateDuelControl() throws Exception {
        var menu = resource(MAIN);
        assertFalse(menu.contains("arena.queue.rounds"));
        assertTrue(menu.getString("arena.buttons.rounds.name", "").contains("{value}"));
        for (var key : List.of("join", "remove", "select", "preview", "challenge", "chosen")) {
            var lore = menu.getStringList("arena.queue." + key);
            assertFalse(lore.isEmpty(), key);
            assertTrue(lore.stream().noneMatch(line -> line.contains("先赢") || line.contains("{wins}") || line.contains("{detail}")), key);
        }
    }

    @Test void freshMenuKeepsOldEntriesAndAddsBothDuelTypes() throws Exception {
        var menu = resource(MAIN);
        FilesConfig.validate(resource("config.yml"), menu);
        assertOldButtons(menu, OLD_SLOTS);
        assertEquals(3, menu.getInt("buttons.duel-mace.slot", -1));
        assertEquals(5, menu.getInt("buttons.duel-crystal.slot", -1));
        assertEquals("MACE", menu.getString("buttons.duel-mace.material"));
        assertEquals("END_CRYSTAL", menu.getString("buttons.duel-crystal.material"));
        for (String mode : MODES) {
            String path = "buttons.duel-" + mode;
            assertTrue(menu.getString(path + ".name", "").contains(mode.equals("mace") ? "重锤" : "水晶"), path);
            assertFalse(menu.getStringList(path + ".lore").isEmpty(), path);
        }
    }

    @Test void legacyMenuOnlyMovesMissingEntriesAndReloadIsStable() throws Exception {
        var defaults = resource(MAIN);
        var config = resource("config.yml");
        for (boolean occupied : List.of(false, true)) {
            var owner = resource(MAIN);
            owner.set("config_version", 2);
            owner.set("buttons.duel-mace", null);
            owner.set("buttons.duel-crystal", null);
            owner.set("buttons.quick.name", "服主自定义快速加入");
            owner.set("buttons.duel-flash.lore", List.of("自定义闪光说明"));
            var slots = new HashMap<>(OLD_SLOTS);
            if (occupied) {
                slots.put("quick", 3);
                slots.put("duel-sword", 5);
            }
            slots.forEach((key, slot) -> owner.set("buttons." + key + ".slot", slot));
            FilesConfig.merge(owner, defaults);
            FilesConfig.validate(config, owner);
            assertOldButtons(owner, slots);
            assertEquals("服主自定义快速加入", owner.getString("buttons.quick.name"));
            assertEquals(List.of("自定义闪光说明"), owner.getStringList("buttons.duel-flash.lore"));
            var used = new HashSet<>(slots.values());
            int size = owner.getInt("layout.main-size");
            used.add(size - 5);
            for (String mode : MODES) {
                String path = "buttons.duel-" + mode;
                int slot = owner.getInt(path + ".slot", -1);
                assertTrue(slot >= 0 && slot < size && used.add(slot), path);
                if (!occupied) assertEquals(defaults.getInt(path + ".slot"), slot);
                for (String field : List.of(".name", ".material", ".lore")) {
                    assertEquals(defaults.get(path + field), owner.get(path + field), path + field);
                }
            }
            String migrated = owner.saveToString();
            FilesConfig.merge(owner, defaults);
            assertEquals(migrated, owner.saveToString());
        }
    }

    private static void assertOldButtons(YamlConfiguration menu, Map<String, Integer> slots) {
        slots.forEach((key, slot) -> {
            String path = "buttons." + key;
            assertEquals(slot.intValue(), menu.getInt(path + ".slot", -1), path);
            assertFalse(menu.getString(path + ".name", "").isBlank(), path);
            assertFalse(menu.getString(path + ".material", "").isBlank(), path);
        });
    }

    @Test void restoringOneMissingButtonRespectsTheOtherCustomDuelSlot() throws Exception {
        var config = resource("config.yml");
        var defaults = resource(MAIN);
        for (String missing : MODES) {
            String absent = "buttons.duel-" + missing;
            String other = missing.equals("mace") ? "buttons.duel-crystal" : "buttons.duel-mace";
            int taken = defaults.getInt(absent + ".slot");
            var owner = resource(MAIN);
            owner.set(absent, null);
            owner.set(other + ".slot", taken);
            owner.set(other + ".name", "服主自定义决斗");
            FilesConfig.merge(owner, defaults);
            FilesConfig.validate(config, owner);
            assertEquals(taken, owner.getInt(other + ".slot"));
            assertEquals("服主自定义决斗", owner.getString(other + ".name"));
            assertTrue(owner.isInt(absent + ".slot"));
            assertNotEquals(taken, owner.getInt(absent + ".slot"));
            assertEquals(defaults.getString(absent + ".name"), owner.getString(absent + ".name"));
        }
    }

    @Test void explicitConflictsAndInvalidSlotsAreRejectedForBothButtons() throws Exception {
        var config = resource("config.yml");
        var defaults = resource(MAIN);
        int size = defaults.getInt("layout.main-size");
        for (String mode : MODES) {
            String path = "buttons.duel-" + mode + ".slot";
            int other = defaults.getInt(mode.equals("mace") ? "buttons.duel-crystal.slot" : "buttons.duel-mace.slot");
            for (int slot : List.of(-1, size, size - 5, OLD_SLOTS.get("quick"), other)) {
                var owner = resource(MAIN);
                owner.set(path, slot);
                assertThrows(IllegalArgumentException.class, () -> {
                    FilesConfig.merge(owner, defaults);
                    FilesConfig.validate(config, owner);
                }, path + "=" + slot);
            }
        }
    }

    @Test void playerPermissionsAndHelpAreAvailableAfterUpgrade() throws Exception {
        var descriptor = resource("plugin.yml");
        var messages = resource("messages.yml");
        var owner = new YamlConfiguration();
        owner.set("config_version", 2);
        owner.set("help-player", List.of("已有帮助"));
        FilesConfig.merge(owner, messages);
        assertEquals(List.of("已有帮助"), owner.getStringList("help-player"));
        assertTrue(Commands.ROOTS.contains("tabtps"));
        assertEquals("arena.tabtps", descriptor.getString("commands.tabtps.permission"));
        assertTrue(descriptor.getBoolean("permissions.arena.tabtps.default"));
        for (String path : List.of("help-common-title", "help-ping", "help-party", "help-settings",
                "help-challenge", "help-challenge-answer", "help-tabtps", "help-common-more", "tabtps-usage")) {
            String line = messages.getString(path, "");
            assertFalse(line.isBlank(), path);
            assertEquals(line, owner.getString(path), path);
        }
        for (String mode : MODES) {
            assertTrue(descriptor.getBoolean("permissions.arena.duel." + mode + ".default"), mode);
            String path = "help-duels." + mode;
            String line = messages.getString(path, "");
            assertTrue(line.contains("/quick " + mode), path);
            assertTrue(line.contains(mode.equals("mace") ? "重锤" : "水晶"), path);
            assertEquals(line, owner.getString(path));
        }
    }

    @Test void personalFlashCommandIsIndependentlyOpGatedAndHasBundledMessages() throws Exception {
        var descriptor=resource("plugin.yml");
        var messages=resource("messages.yml");
        var owner=new YamlConfiguration();
        owner.set("config_version",2);
        FilesConfig.merge(owner,messages);
        assertNull(descriptor.getString("commands.arena.permission"));
        assertEquals("op",descriptor.getString("permissions.arena.flash.default"));
        for(String key:List.of("help-flash","flash-mode-usage","flash-mode-unavailable",
                "flash-mode-enabled","flash-mode-disabled")){
            assertFalse(messages.getString(key,"").isBlank(),key);
            assertEquals(messages.getString(key),owner.getString(key),key);
        }
    }

    @Test void menuPlaceholdersMatchTheValuesProvidedToEachControl() throws Exception {
        var menu = resource(MAIN);
        var expected = new HashMap<String, Set<String>>();
        for(String state:List.of("enabled","disabled")){
            expected.put("pvp.maps."+state+".name", Set.of("map"));
            expected.put("pvp.maps."+state+".lore", Set.of("type","solo","duo","action"));
        }
        expected.put("pvp.maps.bedwars-lore",Set.of("type","solo","action"));
        expected.put("arena.queue.count-name", Set.of("playing"));
        expected.put("arena.queue.counts", Set.of("queued", "playing"));
        expected.put("titles.arena-settings", Set.of("mode", "kit"));
        expected.put("titles.arena-players", Set.of("title"));
        expected.put("titles.arena-invite", Set.of("title"));
        expected.put("titles.arena-atlas", Set.of("count"));
        expected.put("titles.arena-maps", Set.of("count"));
        expected.put("titles.arena-map-biomes", Set.of("size"));
        expected.put("titles.arena-sound", Set.of("volume"));
        expected.put("titles.arena-wait", Set.of("state", "kit"));
        expected.put("arena.buttons.profile.lore", Set.of("player", "count"));
        expected.put("arena.buttons.atlas.lore", Set.of("count"));
        expected.put("arena.buttons.map-select.name", Set.of("map"));
        expected.put("arena.buttons.map-select.lore", Set.of("size"));
        for(String category:List.of("small","medium","large"))
            expected.put("arena.buttons.map-"+category+".lore", Set.of("count"));
        expected.put("arena.buttons.map-world-size.name", Set.of("size"));
        expected.put("arena.buttons.map-floor.name", Set.of("surface"));
        expected.put("arena.buttons.map-floor.lore", Set.of("surface","size","depth"));
        expected.put("arena.buttons.map-biome.name", Set.of("biome"));
        expected.put("arena.buttons.map-biome.lore", Set.of("size"));
        expected.put("arena.buttons.sounds.lore", Set.of("volume"));
        expected.put("arena.buttons.edit.name", Set.of("kit"));
        expected.put("party-ui.edit.name", Set.of("kit"));
        expected.put("party-ui.profile.lore", Set.of("player","count"));
        expected.put("arena.duel-header",Set.of("kit","map","splash","bounce","health","health-hint"));
        expected.put("arena.buttons.duel-send.lore",Set.of("kit","player","map"));
        expected.put("buttons.bounce.name",Set.of("value"));
        expected.put("arena.buttons.target.name", Set.of("target"));
        expected.put("arena.buttons.target.lore", Set.of("action"));
        expected.put("arena.buttons.watching.name",Set.of("mode","map"));
        expected.put("arena.buttons.watching.lore",Set.of("players","count"));
        expected.put("arena.buttons.monster-info.lore",Set.of("kit","players","health","health-hint"));
        expected.put("arena.buttons.monster-invite.lore",Set.of("players"));
        expected.put("arena.buttons.monster-full.lore",Set.of("players"));
        expected.put("arena.buttons.custom-kit.monster-lore",Set.of("loadout"));
        expected.put("titles.arena-flash-monsters",Set.of("side","page","pages"));
        expected.put("titles.arena-monster-gear",Set.of("side","page","pages"));
        expected.put("titles.arena-monster-items",Set.of("side","type","slot"));
        expected.put("arena.buttons.flash-monster-entry.lore",Set.of("allies","enemies","ally-mode","enemy-mode"));
        for(String suffix:List.of("start","start-disabled"))
            expected.put("arena.buttons.flash-monster-"+suffix+".lore",Set.of("allies","enemies","ally-mode","enemy-mode","only"));
        for(String suffix:List.of("allies","enemies")){
            expected.put("arena.buttons.flash-monster-"+suffix+".name",Set.of("count"));
            expected.put("arena.buttons.flash-monster-"+suffix+".lore",Set.of("mode","state"));
        }
        expected.put("arena.buttons.flash-monster-mode.name",Set.of("side","mode"));
        expected.put("arena.buttons.flash-monster-mode.lore",Set.of("flash","normal"));
        expected.put("arena.buttons.flash-monster-gear.name",Set.of("side"));
        expected.put("arena.buttons.flash-monster-gear-type.name",Set.of("type"));
        expected.put("arena.buttons.flash-monster-gear-type.lore",Set.of("blocked"));
        expected.put("arena.buttons.flash-monster-slot.name",Set.of("slot"));
        expected.put("arena.buttons.flash-monster-slot.lore",Set.of("HAND","OFF_HAND","HEAD","CHEST","LEGS","FEET"));
        expected.put("arena.buttons.flash-monster-item.name",Set.of("item","state"));
        expected.put("arena.buttons.flash-monster-item.lore",Set.of("action"));
        expected.put("arena.buttons.flash-monster-type.name",Set.of("type","value"));
        expected.put("arena.buttons.flash-monster-type.lore",Set.of("side","value","total"));
        expected.put("arena.buttons.flash-monster-weight.name",Set.of("value"));
        expected.put("arena.buttons.flash-monster-weight.lore",Set.of("side"));
        expected.put("arena.buttons.ffa-info.name",Set.of("kit"));
        expected.put("arena.buttons.ffa-info.lore",Set.of("players","health","health-hint"));
        expected.put("arena.buttons.ffa-start.lore",Set.of("kit","players"));
        expected.put("arena.buttons.split-info.name", Set.of("kit"));
        expected.put("arena.buttons.split-info.lore", Set.of("red","blue","health","health-hint"));
        expected.put("arena.health-display.lore", Set.of("health","health-hint"));
        expected.put("arena.buttons.split-red.name", Set.of("red"));
        expected.put("arena.buttons.split-blue.name", Set.of("blue"));
        expected.put("arena.buttons.split-start.lore", Set.of("kit","red","blue"));
        expected.put("arena.buttons.flash-confirm.lore",Set.of("map"));
        expected.put("arena.buttons.rounds.name", Set.of("value"));
        expected.put("arena.buttons.match-rounds.name", Set.of("value"));
        expected.put("arena.buttons.start.name", Set.of("action"));
        expected.put("arena.buttons.start.lore", Set.of("kit", "map"));
        expected.put("arena.buttons.accept.lore", Set.of("mode"));
        expected.put("titles.room", Set.of("room"));
        expected.put("titles.catalog", Set.of("page"));
        expected.put("titles.admin-kits", Set.of("page"));
        expected.put("titles.admin-kits-special",Set.of("page"));
        expected.put("titles.arena-spectator-equipment",Set.of("player"));
        expected.put("arena.buttons.duo.lore",Set.of("mode","mate"));
        expected.put("titles.arena-profile", Set.of("player"));
        expected.put("titles.arena-profile-settings", Set.of("player"));
        expected.put("preferences.current", Set.of("value"));
        expected.put("profile.info.name", Set.of("player"));
        expected.put("profile.info.lore", Set.of("playtime"));
        expected.put("profile.stats.lore", Set.of("matches","kills","deaths","kd"));
        expected.put("profile.settings.name", Set.of("player"));
        expected.put("profile.settings.lore", Set.of("sidebar","boss","time","watch","duel"));
        expected.put("profile.results.name", Set.of("winrate"));
        expected.put("profile.results.lore", Set.of("wins","losses","draws"));
        expected.put("texts.admin-kit-lore", Set.of("id"));
        expected.put("texts.admin-editor-lore", Set.of("slot"));
        expected.put("texts.room-name", Set.of("room"));
        expected.put("texts.room-lore", Set.of("mode", "map", "players", "capacity", "state"));
        expected.put("buttons.settings.lore", Set.of("mode", "map"));
        expected.put("texts.member-name", Set.of("color", "player"));
        expected.put("texts.member-lore", Set.of("team", "ready"));
        expected.put("texts.editor-empty", Set.of("slot"));
        expected.put("texts.editor-lore", Set.of("slot"));
        expected.put("room-choice.kit", Set.of("slots","items"));
        expected.put("room-choice.big-kit", Set.of("slots","items"));
        expected.put("room-choice.map", Set.of("size"));
        expected.put("room-choice.item", Set.of("slot"));
        expected.put("enchantment-dialog.summary", Set.of("slot"));
        expected.put("room-choice.preset", Set.of("map","kit","teams","size","rule","seconds","build","friendly"));
        expected.put("titles.admin-maps",Set.of("count"));
        expected.put("pvp.arrow-settings.amount",Set.of("value"));
        expected.put("pvp.arrow-settings.ticks",Set.of("value"));
        expected.put("admin-maps.name",Set.of("map","id"));
        expected.put("admin-maps.lore",Set.of("size","state"));
        expected.put("buttons.admin-kit-wins.name",Set.of("wins"));
        expected.put("rogue-draw.dialog-title",Set.of("round"));
        expected.put("rogue-draw.dialog-hint",Set.of("seconds"));
        expected.put("titles.arena-watch-group",Set.of("group"));
        expected.put("titles.arena-watch-filtered",Set.of("kit"));
        expected.put("rogue-draw.countdown",Set.of("seconds"));
        expected.put("rogue-draw.waiting",Set.of("card"));
        expected.put("rogue-draw.progress",Set.of("chosen","total","seconds"));
        expected.put("arena.queue.rogue-rule",Set.of("pool"));
        expected.put("arena.buttons.fixed-rounds.name",Set.of("value"));
        expected.put("arena.buttons.rogue-pool.name",Set.of("pool"));
        expected.put("arena.buttons.rogue-pool.lore",Set.of("gear","supplies","full"));
        expected.put("arena.buttons.pit-map.lore",Set.of("size","outer"));
        expected.put("arena.buttons.pit-info.name",Set.of("size"));
        expected.put("arena.buttons.pit-info.lore",Set.of("outer","scope"));
        expected.put("arena.buttons.pit-reset.lore",Set.of("size"));
        for(String axis:List.of("x","y","z")){
            expected.put("arena.buttons.pit-"+axis+".name",Set.of("value"));
            expected.put("arena.buttons.pit-"+axis+".lore",Set.of("min","max"));
        }
        for (String key : List.of("flash-loadout", "mode", "mode-view", "teams", "team-size", "map", "kit",
                "preset", "rounds", "duration", "goal", "build", "friendly-fire", "spectators", "amount", "charge", "durability", "max-durability")) {
            expected.put("buttons." + key + ".name", Set.of("value"));
        }
        var actual = new HashMap<String, Set<String>>();
        var pattern = Pattern.compile("\\{([^{}]+)}");
        for (String path : menu.getKeys(true)) {
            if (!menu.isString(path) && !menu.isList(path)) continue;
            String text = menu.isList(path) ? String.join("\n", menu.getStringList(path)) : menu.getString(path, "");
            var matcher = pattern.matcher(text);
            while (matcher.find()) actual.computeIfAbsent(path, key -> new HashSet<>()).add(matcher.group(1));
            String remainder = matcher.replaceAll("");
            assertFalse(remainder.contains("{") || remainder.contains("}"), path);
        }
        assertEquals(expected, actual);
    }
}

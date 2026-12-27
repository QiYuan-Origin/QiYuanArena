package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StudioTest {
    @Test void partyMigrationSeparatesTheEmptyRosterAndKeepsOwnerChanges(){
        var file=new YamlConfiguration();
        file.set("pages.main.size",36);
        file.set("pages.main.rows",6);
        file.set("pages.party-empty.size",36);
        file.set("pages.party-empty.rows",6);
        Studio.migratePartyMenu(file);
        assertEquals(3,file.getInt("pages.party-empty.rows"));
        assertEquals(6,file.getInt("pages.main.rows"));
        file.set("pages.party-empty.rows",4);
        file.set("pages.party-empty.slots.22.name","自定义队伍");
        Studio.migratePartyMenu(file);
        assertEquals(4,file.getInt("pages.party-empty.rows"));
        assertEquals("自定义队伍",file.getString("pages.party-empty.slots.22.name"));
        Studio.validate(file);
    }

    @Test void lobbyBootMigrationOnlyRemovesTheOldDecoration(){
        var config=new org.bukkit.configuration.file.YamlConfiguration();
        var slots=config.createSection("pages.hotbar-lobby.slots");
        for(String id:java.util.List.of("36","40")){
            var cell=slots.createSection(id);
            cell.set("name","&3鞋");
            cell.set("model","minecraft:leather_boots");
            cell.set("decoration",true);
        }
        slots.set("36.right","arena-main");
        FilesConfig.removeLobbyBootDecoration(config);
        assertTrue(slots.contains("36"));
        assertFalse(slots.contains("40"));
        slots.set("36.right",null);
        slots.set("36.name","&3远行靴");
        FilesConfig.removeLobbyBootDecoration(config);
        assertTrue(slots.contains("36"));
    }

    @Test void adminKitCategoryPagesAndPaginationAreRegistered()throws Exception{
        var file=ConfigTest.resource("menus/studio.yml");
        var pages=file.getConfigurationSection("pages");
        var categories=pages.getConfigurationSection("admin-kit-categories");
        var special=pages.getConfigurationSection("admin-kits-special");
        assertNotNull(categories);
        assertNotNull(special);
        assertTrue(Studio.validAction("admin-kits",pages,54));
        assertTrue(Studio.validAction("admin-kits-special",pages,54));
        assertEquals("admin-kits-special-p2",Studio.pageKey("admin-kits-special",1));
        assertArrayEquals(new int[]{0,1,2,3},Arrays.copyOf(Studio.order(categories,54),4));
        assertEquals(49,Studio.order(pages.getConfigurationSection("admin-kits"),54)[45]);
        assertEquals(49,Studio.order(special,54)[49]);
        Studio.validate(file);
    }
    @Test void watchIsVisibleAndBindableWithoutOverwritingOwnerControls()throws Exception{
        var menu=ConfigTest.resource("menus/main.yml");
        var file=ConfigTest.resource("menus/studio.yml");
        var home=file.getConfigurationSection("pages.arena-main");
        assertNotNull(home);
        int watch=menu.getInt("arena.watch-slot");
        assertEquals(44,watch);
        assertEquals("SPYGLASS",menu.getString("arena.buttons.watch.material"));
        assertEquals(watch,Studio.order(home,54)[home.getInt("rows")*9-1]);
        assertTrue(menu.getStringList("arena.buttons.watching.lore").getLast().contains("/leave"));
        assertTrue(Studio.validAction("arena-watch",file.getConfigurationSection("pages"),54));
        assertEquals("arena-watch-p2",Studio.pageKey("arena-watch",1));
        var pane=home.createSection("slots."+watch);
        pane.set("model","minecraft:gray_stained_glass_pane");
        pane.set("decoration",true);
        pane.set("name"," ");
        assertNull(Studio.watchSettings(44,watch,pane,true));
        assertSame(pane,Studio.watchSettings(44,watch,pane,false));
        assertSame(pane,Studio.watchSettings(44,43,pane,true));
        assertSame(pane,Studio.watchSettings(43,watch,pane,true));
        pane.set("deleted",true);
        assertSame(pane,Studio.watchSettings(44,watch,pane,true));
        pane.set("deleted",null);
        pane.set("left","arena-watch");
        assertSame(pane,Studio.watchSettings(44,watch,pane,true));
        Studio.validate(file);
    }
    @Test void matchingFlashPickerRemainsAvailableForItsOpponent()throws Exception{
        var id=UUID.randomUUID();
        var flash=new Menus.Page(id,"flash-loadouts");
        assertFalse(MatchFlow.queueView(flash));
        flash.flashQueue=true;
        assertTrue(MatchFlow.queueView(flash));
        assertTrue(MatchFlow.queueView(new Menus.Page(id,"arena-settings")));
        assertFalse(MatchFlow.queueView(new Menus.Page(id,"layout-edit")));
        var menu=ConfigTest.resource("menus/main.yml");
        var text=new Text(null);
        var plain=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
        assertEquals("左键加入匹配",plain.serialize(text.parse(menu.getString("arena.flash-actions.join"))));
        assertEquals("正在匹配  ·  左键取消",plain.serialize(text.parse(menu.getString("arena.flash-actions.queued"))));
        assertEquals("右键调整排布",plain.serialize(text.parse(menu.getString("arena.flash-actions.edit"))));
    }
    @Test void migrateOnlyOldOffhandAndFillerKeepingTheOtherStudioSlots(){
        var file=new YamlConfiguration();
        var page=file.createSection("pages.free-kit-editor");
        page.set("size",54);
        var order=new ArrayList<>(java.util.stream.IntStream.range(0,54).boxed().toList());
        Collections.swap(order,4,5);Collections.swap(order,47,50);page.set("order",order);
        page.set("slots.4.decoration",true);
        page.set("slots.4.model","minecraft:gray_stained_glass_pane");
        page.set("slots.4.name"," ");
        page.set("slots.50.model","minecraft:lava_bucket");
        page.set("slots.4.right","arena-atlas");
        Studio.migrateOffhand(page);
        assertEquals(5,Studio.order(page,54)[4]);
        page.set("slots.4.right",null);
        page.set("slots.5.model","minecraft:shield");
        Studio.migrateOffhand(page);
        assertEquals(5,Studio.order(page,54)[4]);
        page.set("slots.5",null);
        Studio.migrateOffhand(page);
        Studio.migrateOffhand(page);
        Studio.validate(file);
        assertEquals(FreeKit.position(40),Studio.order(page,54)[4]);
        assertNull(Studio.item(page,4));
        assertTrue(Studio.item(page,5).getBoolean("decoration"));
        assertEquals(50,Studio.order(page,54)[47]);
        assertEquals("minecraft:lava_bucket",Studio.item(page,50).getString("model"));
    }
    @Test void queuePreservesSpacerRowsAndExplicitHeights(){
        var file=new YamlConfiguration();
        var page=file.createSection("pages.arena-settings-queue");
        page.set("size",54);
        page.set("slots.27.decoration",true);
        page.set("slots.27.model","minecraft:gray_stained_glass_pane");
        page.set("slots.36.deleted",true);
        var order=new ArrayList<>(java.util.stream.IntStream.range(0,54).boxed().toList());
        Collections.swap(order,49,53);
        page.set("order",order);
        Studio.validate(file);
        assertFalse(page.contains("rows"));
        assertArrayEquals(order.stream().mapToInt(Integer::intValue).toArray(),Studio.order(page,54));
        assertTrue(page.getBoolean("slots.36.deleted"));
        for(int rows:List.of(4,5,6)){
            page.set("rows",rows);
            Studio.validate(file);
            assertEquals(rows,page.getInt("rows"));
            assertEquals(order,page.getIntegerList("order"));
        }
    }
    @Test void queueDefaultsMatchStudioLayout()throws Exception{
        var file=ConfigTest.resource("menus/studio.yml");
        var page=file.getConfigurationSection("pages.arena-settings-queue");
        assertEquals(6,page.getInt("rows",page.getInt("size")/9));
        int[] order=Studio.order(page,54);
        assertArrayEquals(new int[]{27,28,46,30,8,32,33,34,35,36,37,38,39,40,41,42,43,44},Arrays.copyOfRange(order,27,45));
        assertEquals(45,order[45]);
        assertEquals(53,order[53]);
        assertEquals(29,order[52]);
        assertEquals(31,order[8]);
        assertEquals(0,order[0]);
        assertArrayEquals(new int[]{13,12,14,22,19,15,20},Arrays.copyOfRange(order,10,17));
        assertArrayEquals(new int[]{11,21,10,16,25},Arrays.copyOfRange(order,19,24));
    }
    @Test void resizedPageKeepsHiddenSlotsAndCustomTargets()throws Exception{
        var file=new YamlConfiguration();
        file.loadFromString("pages:\n  arena-main:\n    size: 54\n    rows: 2\n    slots:\n      '43': {deleted: true}\n      '5': {source: 20, left: custom-duel, right: arena-atlas, shiftRight: none, count: 16}\n  custom-duel: {size: 54, rows: 3, title: '约战', custom: true}\n");
        Studio.validate(file);
        var page=file.getConfigurationSection("pages.arena-main");
        assertEquals(54,Studio.capacity(page,54));
        var item=Studio.item(page,5);
        assertEquals("custom-duel",Studio.action(item,false,true));
        assertEquals("arena-atlas",Studio.action(item,true,false));
        assertEquals("none",Studio.action(item,true,true));
        assertEquals("native",Studio.action(null,true,false));
        file.set("pages.custom-duel",null);
        assertThrows(IllegalArgumentException.class,()->Studio.validate(file));
    }
    @Test void invalidRowsCountAndUnknownActionAreRejected(){
        for(String field:List.of("rows: 0","rows: 7","slots: {'1': {count: 65}}","slots: {'1': {left: 'slot:54'}}",
                "slots: {'1': {right: 'unbound'}}","slots: {'2': {source: -1}}","slots: {'8': {deleted: 1}}")){
            var file=new YamlConfiguration();
            assertDoesNotThrow(()->file.loadFromString("pages:\n  arena-main:\n    size: 54\n    "+field));
            assertThrows(IllegalArgumentException.class,()->Studio.validate(file));
        }
    }
    @Test void inventoriesSupportLegacyAndExtendedSlots()throws Exception{
        var file=new YamlConfiguration();
        file.loadFromString("pages:\n  hotbar-lobby: {size: 41, slots: {'40': {button: true, decoration: true, model: 'minecraft:compass', right: arena-main}}}\n  kit-vanilla: {size: 41, slots: {'9': {material: obsidian, count: 64}, '36': {deleted: true}}}\n  kit-flash: {size: 41, slots: {'40': {source: 18}}}\n  kit-flash-arsenal: {size: 41}\n  kit-flash-mace: {size: 41}");
        assertThrows(IllegalArgumentException.class,()->Studio.validate(file));
        FilesConfig.removeRetiredFlashTemplates(file);
        Studio.validate(file);
        assertFalse(file.contains("pages.kit-flash-arsenal"));
        assertFalse(file.contains("pages.kit-flash-mace"));
        assertTrue(file.contains("pages.kit-flash.slots.40"));
        assertEquals(41,Studio.order(file.getConfigurationSection("pages.hotbar-lobby"),41).length);
        for(String bad:List.of("kit-typo: {size: 41}","kit-sword: {size: 54}","kit-mace: {size: 41, slots: {'0': {source: 41}}}",
                "kit-vanilla: {size: 41, slots: {'40': {left: close}}}","hotbar-waiting: {size: 41, slots: {'41': {deleted: true}}}")){
            var rejected=new YamlConfiguration();
            rejected.loadFromString("pages:\n  "+bad);
            assertThrows(IllegalArgumentException.class,()->Studio.validate(rejected));
        }
    }
    @Test void retiredStudioPagesDoNotBlockOtherMenus() {
        var file=new YamlConfiguration();
        file.set("pages.catalog.size",54);
        for(String id:List.of("kit-hop","kit-hoplite","artifacts","artifacts-p2","hoplite-souls")){
            assertTrue(Studio.retiredPage(id),id);
            file.set("pages."+id+".size",17);
            assertNull(Studio.pageStyle(file,id,0,17).base());
        }
        for(String id:List.of("kit-flash","kit-hopper","custom-artifacts","catalog","arena-settings-monsters"))
            assertFalse(Studio.retiredPage(id),id);
        assertDoesNotThrow(()->Studio.validate(file));
        assertDoesNotThrow(()->StudioKits.verify(null,file));
        assertThrows(IllegalArgumentException.class,()->StudioKits.apply(null,file,"hop",new org.bukkit.inventory.ItemStack[41]));
    }
    @Test void independentPages(){
        assertEquals("arena-map-biomes-p2",Studio.pageKey("arena-map-biomes",1));
        assertEquals("catalog-p34",Studio.pageKey("catalog",33));
        assertEquals("ammo-p2",Studio.pageKey("ammo",1));
        assertEquals("free-kit-catalog-p2",Studio.pageKey("free-kit-catalog",1));
        assertEquals("rooms-p2",Studio.pageKey("rooms",1));
        assertEquals("room-p2",Studio.pageKey("room",1));
        assertEquals("arena-maps-mace-p2",Studio.pageKey("arena-maps-mace",1));
        assertEquals("ammo",Studio.pageKey("ammo",0));
    }
    @Test void pagesShareFrameAndReplaceOverridesByLogicalSlot()throws Exception{
        var file=new YamlConfiguration();
        file.loadFromString("""
            pages:
              catalog:
                size: 54
                title: '目录 {page}/{pages}'
                rows: 5
                slots:
                  '0': {name: '首页物品'}
                  '45': {name: '上一页 {page}', lore: ['共 {pages} 页']}
                  '49': {name: '返回'}
              catalog-p2:
                size: 54
                rows: 4
                slots:
                  '0': {name: '第二页物品'}
                  '45': {sound: tab}
              ammo-p2:
                size: 54
                title: '旧版独立页'
                slots:
                  '45': {model: 'minecraft:white_stained_glass_pane'}
              free-kit-catalog:
                size: 54
                slots:
                  '4': {name: '当前装备 {slot}'}
                  '9': {name: '首页物品'}
                  '35': {name: '首页物品'}
                  '36': {name: '上一页'}
            """);
        var base=file.getConfigurationSection("pages.catalog");
        var second=file.getConfigurationSection("pages.catalog-p2");
        var order=new ArrayList<>(java.util.stream.IntStream.range(0,54).boxed().toList());
        Collections.swap(order,3,45);
        base.set("order",order);
        Studio.validate(file);
        assertEquals("首页物品",Studio.pageStyle(file,"catalog",0,54).slot(0).getString("name"));
        var page=Studio.pageStyle(file,"catalog",1,54);
        assertSame(base,page.field("title"));
        assertSame(second,page.field("rows"));
        assertEquals(45,Studio.order(page.field("order"),54)[3]);
        assertEquals("第二页物品",page.slot(0).getString("name"));
        assertEquals("返回",page.slot(49).getString("name"));
        assertEquals("tab",page.slot(45).getString("sound"));
        assertFalse(page.slot(45).contains("name"));
        assertFalse(page.slot(45).contains("lore"));
        var third=Studio.pageStyle(file,"catalog",2,54);
        assertNull(third.slot(0));
        assertSame(base,third.field("rows"));
        assertEquals("上一页 {page}",third.slot(45).getString("name"));
        var legacy=Studio.pageStyle(file,"ammo",1,54);
        assertEquals("旧版独立页",legacy.field("title").getString("title"));
        assertNull(legacy.field("rows"));
        assertEquals("minecraft:white_stained_glass_pane",legacy.slot(45).getString("model"));
        var free=Studio.pageStyle(file,"free-kit-catalog",1,54);
        assertEquals("当前装备 {slot}",free.slot(4).getString("name"));
        assertNull(free.slot(9));
        assertNull(free.slot(35));
        assertEquals("上一页",free.slot(36).getString("name"));
    }
    @Test void navigationKeepsItsRealClickAndUsesStaticFillerAtPageEnds(){
        var page=new Menus.Page(UUID.randomUUID(),"catalog");
        page.previousSlot=45;page.nextSlot=53;
        page.order=java.util.stream.IntStream.range(0,54).toArray();
        page.order[3]=45;page.order[45]=3;
        var entry=new YamlConfiguration().createSection("slot");
        entry.set("model","minecraft:white_stained_glass_pane");
        entry.set("name","回到上一页");
        entry.set("source",4);
        for(String trigger:Studio.TRIGGERS)entry.set(trigger,"none");
        var real=Studio.pageSlotSettings(page,45,entry,true);
        assertEquals("回到上一页",real.getString("name"));
        assertEquals("minecraft:white_stained_glass_pane",real.getString("model"));
        assertEquals("native",Studio.action(real,false,false));
        assertEquals("native",Studio.action(real,true,true));
        assertFalse(real.contains("source"));
        assertEquals("tab",Studio.cue(page,3));
        assertNull(Studio.pageSlotSettings(page,45,entry,false));
        assertNull(Studio.pageSlotSettings(page,53,entry,false));
        entry.set("deleted",true);
        assertEquals("minecraft:white_stained_glass_pane",Studio.pageSlotSettings(page,45,entry,true).getString("model"));
        entry.set("deleted",null);
        entry.set("decoration",true);
        var fromFiller=Studio.pageSlotSettings(page,45,entry,true);
        assertEquals("minecraft:white_stained_glass_pane",fromFiller.getString("model"));
        assertFalse(fromFiller.getBoolean("decoration"));
        assertNull(Studio.pageSlotSettings(page,45,entry,false));
        entry.set("name"," ");
        var filler=Studio.pageSlotSettings(page,45,entry,false);
        assertTrue(filler.getBoolean("decoration"));
        assertFalse(filler.contains("source"));
        assertEquals("native",Studio.action(filler,false,true));
        assertSame(entry,Studio.pageSlotSettings(page,46,entry,false));
    }
    @Test void newKitRetainsNativeCreationActionAcrossOlderStudioDrafts(){
        var page=new Menus.Page(UUID.randomUUID(),"admin-kits");
        var styled=new YamlConfiguration().createSection("slot");
        styled.set("name","&a新建 Kit");
        styled.set("model","minecraft:lime_dye");
        styled.set("source",18);
        styled.set("left","admin-kit-categories");
        var live=Studio.pageSlotSettings(page,46,styled,true);
        assertEquals("&a新建 Kit",live.getString("name"));
        assertFalse(live.contains("source"));
        assertEquals("native",Studio.action(live,false,false));
        styled.set("decoration",true);
        assertNull(Studio.pageSlotSettings(page,46,styled,true));
        styled.set("decoration",null);
        styled.set("deleted",true);
        assertNull(Studio.pageSlotSettings(page,46,styled,true));
    }
    @Test void livePageTextAndSlicesUseTheActualPageCount(){
        var page=new Menus.Page(UUID.randomUUID(),"room");
        page.pageIndex=2;page.pageCount=4;page.previousSlot=46;page.nextSlot=52;
        assertEquals("第 3/4 页",Studio.pageText("第 {page}/{pages} 页",page));
        var free=new Menus.Page(UUID.randomUUID(),"free-kit-catalog");
        free.titleValues=Map.of("slot","头盔");
        free.pageIndex=1;free.pageCount=3;free.previousSlot=36;free.nextSlot=44;
        assertEquals("头盔 · 2/3",Studio.pageText("{slot} · {page}/{pages}",free));
        var entries=java.util.stream.IntStream.range(0,46).boxed().toList();
        assertEquals(45,Menus.pageItems(entries,-1).size());
        assertEquals(List.of(45),Menus.pageItems(entries,1));
        assertEquals(List.of(45),Menus.pageItems(entries,20));
        assertEquals(List.of(),Menus.pageItems(List.of(),20));
    }
    @Test void legacyBoxCopyLeavesEachCellConnectedToItsOwnItem(){
        var page=new Menus.Page(UUID.randomUUID(),"box");
        var entry=new YamlConfiguration().createSection("slot");
        entry.set("source",0);
        entry.set("decoration",true);
        entry.set("model","minecraft:glass_pane");
        entry.set("right","native");
        entry.set("count",1);
        entry.set("name","&7空格");
        entry.set("lore",List.of("&e点击选择物品"));
        entry.set("inheritLore",List.of(0));
        for(int slot:List.of(1,13,26)){
            var style=Studio.pageSlotSettings(page,slot,entry,false);
            assertFalse(style.contains("source"));
            assertFalse(style.contains("decoration"));
            assertEquals("minecraft:glass_pane",style.getString("model"));
            assertEquals("native",style.getString("right"));
        }
        assertSame(entry,Studio.pageSlotSettings(page,0,entry,false));
        assertSame(entry,Studio.pageSlotSettings(page,27,entry,false));
        Collections.addAll(page.filledSlots,0,13,26);
        for(int slot:page.filledSlots){
            var style=Studio.pageSlotSettings(page,slot,entry,false);
            for(String field:List.of("source","decoration","model","count","name","lore","inheritLore"))
                assertFalse(style.contains(field),field);
            assertEquals("native",style.getString("right"));
        }
    }
    @Test void duelReservesOnlyConditionalFrameControlsInThePublishedOrder()throws Exception{
        var draft=ConfigTest.resource("menus/studio.yml").getConfigurationSection("pages.arena-settings-duel");
        var slots=ConfigTest.resource("menus/main.yml").getConfigurationSection("arena.slots");
        var page=new Menus.Page(UUID.randomUUID(),"arena-settings");
        page.studioId="arena-settings-duel";
        page.conditionalFrameSlots=Set.of(slots.getInt("option"),slots.getInt("edit"),slots.getInt("map"),ArenaLobby.DUEL_SEND_SOURCE);
        var order=Studio.order(draft,54);
        var expected=Map.of(8,33,49,31,52,29,53,49);
        for(int i=0;i<54;i++){
            int slot=order[i];
            assertEquals(expected.containsKey(i),Studio.fallbackControl(page,slot,i,54,Studio.item(draft,slot)),"physical "+i);
            if(expected.containsKey(i))assertEquals(expected.get(i),slot);
        }
        assertFalse(Studio.fallbackControl(page,33,31,54,null));
        assertFalse(Studio.fallbackControl(page,34,53,54,null));
        assertTrue(Studio.fallbackControl(page,31,40,45,null));
        var owner=new YamlConfiguration();
        owner.set("source",35);
        assertFalse(Studio.fallbackControl(page,33,8,54,owner));
        owner.set("source",null);
        owner.set("deleted",true);
        assertFalse(Studio.fallbackControl(page,33,8,54,owner));
        owner.set("deleted",null);
        owner.set("decoration",true);
        assertFalse(Studio.fallbackControl(page,33,8,54,owner));
    }
    @Test void noImplicitBottomRightPaneInSettingsOrCatalog()throws Exception{
        var file=ConfigTest.resource("menus/studio.yml");
        var page=new Menus.Page(UUID.randomUUID(),"arena-settings");
        var draft=file.getConfigurationSection("pages.arena-settings-queue");
        int size=draft.getInt("rows",draft.getInt("size")/9)*9;
        var order=new ArrayList<>(Arrays.stream(Studio.order(draft,54)).boxed().toList());
        Collections.swap(order,size-1,order.indexOf(49));
        draft.set("order",order);
        assertFalse(Studio.fallbackControl(page,Studio.order(draft,54)[size-1],size-1,size,null));
        Collections.swap(order,size-1,order.indexOf(35));
        draft.set("order",order);
        draft.set("slots.35.decoration",true);
        draft.set("slots.35.model","minecraft:gray_stained_glass_pane");
        int logical=Studio.order(draft,54)[size-1];
        assertEquals(35,logical);
        assertFalse(Studio.fallbackControl(page,logical,size-1,size,Studio.item(draft,logical)));
        for(int visible:List.of(36,45,54)){
            for(int i=0;i<visible;i++)
                assertFalse(Studio.fallbackControl(page,order.get(i),i,visible,null),"physical "+i);
        }
        var removed=new YamlConfiguration().createSection("slot");
        removed.set("deleted",true);
        assertFalse(Studio.fallbackControl(page,logical,size-1,size,removed));
        var catalog=new Menus.Page(UUID.randomUUID(),"free-kit-catalog");
        catalog.previousSlot=36;catalog.nextSlot=44;
        assertFalse(Studio.fallbackControl(catalog,36,8,54,null));
        assertFalse(Studio.fallbackControl(catalog,4,4,54,null));
        assertFalse(Studio.fallbackControl(catalog,44,53,54,null));
        assertFalse(Studio.fallbackControl(catalog,34,53,54,null));
        for(String kind:List.of("box","editor","layout-edit","free-kit-editor","custom-page"))
            assertFalse(Studio.fallbackControl(new Menus.Page(UUID.randomUUID(),kind),20,26,27,null));
    }
    @Test void slotOrderIsDisplayToAction(){
        var file=new YamlConfiguration();
        var page=file.createSection("pages.hotbar-lobby");
        page.set("size",9);page.set("order",List.of(4,8,2,3,0,5,6,7,1));
        page.set("slots.4.sound","move");
        Studio.validate(file);
        int[] order=Studio.order(page,9);
        assertEquals(4,order[0]);
        assertEquals("move",Studio.item(page,order[0]).getString("sound"));
        assertArrayEquals(new int[]{0,1,2,3,4,5,6,7,8},Studio.order(null,9));
    }
    @Test void shulkerAndChargedBowKeepRealContents()throws Exception{
        var file=new YamlConfiguration();
        file.loadFromString("""
            pages:
              kit-vanilla:
                size: 41
                slots:
                  '1':
                    material: red_shulker_box
                    contents:
                      '0':
                        material: crossbow
                        max-durability: 1000
                        durability: 250
                        charge: {material: tipped_arrow, potion: LONG_POISON}
                      '26':
                        material: tipped_arrow
                        potion: STRONG_HEALING
                        count: 64
            """);
        Studio.validate(file);
        var box=file.getConfigurationSection("pages.kit-vanilla.slots.1.contents");
        assertEquals(750,StudioKits.spec(box.getConfigurationSection("0"),0).durability().damage());
        assertEquals(64,StudioKits.spec(box.getConfigurationSection("26"),26).amount());
        box.set("0.charge.material","stone");
        assertThrows(IllegalArgumentException.class,()->Studio.validate(file));
        box.set("0.charge.material","tipped_arrow");
        box.set("26.material","blue_shulker_box");
        assertThrows(IllegalArgumentException.class,()->Studio.validate(file));
        box.set("26.material","tipped_arrow");
        box.set("27.material","arrow");
        assertThrows(IllegalArgumentException.class,()->Studio.validate(file));
    }
    @Test void brokenOverridesAreRejected()throws Exception{
        for(String bad:List.of("order: [0,0,1,2,3,4,5,6,7]","order: [0,1,2,3,4,5,6,7,9]",
                "order: [0,1,2,3,4,5,6,7,'8']","order: [0]","slots: {'9': {name: 'x'}}",
                "slots: {'0': {decoration: true, model: 'minecraft:stone'}}","slots: {'0': {sound: example}}",
                "slots: {'0': {lore: [1]}}","slots: {'0': {model: 'Bad model'}}","slots: {'0': {glint: 1}}")){
            var file=new YamlConfiguration();
            file.loadFromString("pages:\n  hotbar-lobby:\n    size: 9\n    "+bad);
            assertThrows(IllegalArgumentException.class,()->Studio.validate(file),bad);
        }
    }
    @Test void leatherColorRoundTripsOnMenusHotbarAndKitContents()throws Exception{
        var file=new YamlConfiguration();
        file.loadFromString("""
            pages:
              arena-main:
                size: 54
                slots:
                  '20': {model: 'minecraft:leather_helmet', leather-color: '#bb1155'}
              hotbar-lobby:
                size: 41
                slots:
                  '40': {model: 'minecraft:leather_horse_armor', leather-color: ''}
              kit-vanilla:
                size: 41
                slots:
                  '12':
                    material: shulker_box
                    contents:
                      '0': {material: wolf_armor, leather-color: '#D7D532'}
                  '38': {material: leather_chestplate, leather-color: '#17ac80'}
            """);
        var reread=new YamlConfiguration();
        reread.loadFromString(file.saveToString());
        Studio.validate(reread);
        assertEquals("#bb1155",Studio.componentSpec(reread.getConfigurationSection("pages.arena-main.slots.20")).leatherColor());
        assertEquals("",Studio.componentSpec(reread.getConfigurationSection("pages.hotbar-lobby.slots.40")).leatherColor());
        assertEquals("#D7D532",StudioKits.spec(reread.getConfigurationSection("pages.kit-vanilla.slots.12.contents.0"),0).leatherColor());
        assertEquals("#17ac80",StudioKits.spec(reread.getConfigurationSection("pages.kit-vanilla.slots.38"),38).leatherColor());
        reread.set("pages.arena-main.slots.20.model","minecraft:iron_helmet");
        assertThrows(IllegalArgumentException.class,()->Studio.validate(reread));
    }
    @Test void onlyShippedChestSoundsMigrate()throws Exception{
        var defaults=ConfigTest.resource("config.yml");
        var file=new YamlConfiguration();
        file.set("sounds.open.event","minecraft:block.chest.open");file.set("sounds.open.volume",0.55);
        file.set("sounds.back.event","minecraft:block.chest.close");file.set("sounds.back.volume",0.14);
        Audio.migrateDefaults(file,defaults);
        assertEquals("minecraft:block.note_block.harp",file.getString("sounds.open.event"));
        assertEquals("minecraft:block.chest.close",file.getString("sounds.back.event"));
        assertEquals(0.14,file.getDouble("sounds.back.volume"));
        file.set("sounds.open.event","minecraft:block.chest.open");Audio.migrateDefaults(file,defaults);
        assertEquals("minecraft:block.chest.open",file.getString("sounds.open.event"));
        Studio.validate(ConfigTest.resource("menus/studio.yml"));
    }
}

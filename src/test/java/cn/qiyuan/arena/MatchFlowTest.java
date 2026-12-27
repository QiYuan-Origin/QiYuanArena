package cn.qiyuan.arena;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.object.SpriteObjectContents;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MatchFlowTest {
    @Test void monsterAndPartySeriesKeepTheirFirstToTargetAcrossEditsAndRoundRotation()throws Exception{
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        var kits=ConfigTest.resource("kits.yml");
        for(int mode:List.of(2,4)){
            var choice=new ArenaLobby.Choice(mode,"sword","",null,false);
            assertEquals(99,choice.stepWins(1,true).wins());
            assertEquals(1,choice.stepWins(99,false).wins());
            var edited=choice.stepWins(2,false).kit("mace").healthDisplay(true).map("m01").pvp(PvpRules.defaults());
            assertEquals(3,edited.wins());
            var match=room(edited.kit(),mode);
            match.anyMap=true;
            MatchFlow.assignMatchMap(match,"m01",config,presets,kits);
            int inherited=match.roundsToWin;
            MatchFlow.applyWinTarget(match,0);
            assertEquals(inherited,match.roundsToWin);
            if(mode==4)assertEquals(1,inherited);
            MatchFlow.applyWinTarget(match,edited.wins());
            match.wins.put(0,2);
            assertFalse(Games.matchComplete(match,java.util.OptionalInt.of(0)));
            MatchFlow.rotateRound(match,List.of("m01","m02"));
            assertEquals(3,match.roundsToWin);
            assertEquals("m02",match.map);
            match.wins.merge(0,1,Integer::sum);
            assertTrue(Games.matchComplete(match,java.util.OptionalInt.of(0)));
            assertThrows(IllegalArgumentException.class,()->MatchFlow.applyWinTarget(match,100));
            assertThrows(IllegalArgumentException.class,()->MatchFlow.applyWinTarget(match,-1));
        }
        var queue=room("sword",0);
        int original=queue.roundsToWin;
        MatchFlow.applyWinTarget(queue,99);
        assertEquals(original,queue.roundsToWin);
    }

    @Test void roundSelectorIsVisibleOnMonsterAndTeamPagesAndIgnoresFormerBlankPanes()throws Exception{
        var menus=ConfigTest.resource("menus/main.yml");
        var studio=ConfigTest.resource("menus/studio.yml");
        int slot=menus.getInt("arena.slots.match-rounds");
        assertEquals(46,slot);
        var pane=new YamlConfiguration();
        pane.set("decoration",true);
        pane.set("model","minecraft:gray_stained_glass_pane");
        for(String id:List.of("arena-settings-team","arena-team-split","arena-settings-monsters")){
            var page=new Menus.Page(UUID.randomUUID(),id);
            page.roundSelectorSlot=slot;
            assertNull(Studio.pageSlotSettings(page,slot,pane,true));
            assertSame(pane,Studio.pageSlotSettings(page,slot,pane,false));
            var section=studio.getConfigurationSection("pages."+id);
            int physical=Studio.indexOfSlot(Studio.order(section,54),slot);
            assertTrue(physical>=0&&physical<(section==null?54:section.getInt("rows",6)*9),id);
            assertNull(Studio.pageSlotSettings(page,slot,Studio.item(section,slot),true));
        }
    }
    private static final class SavedKitItem extends ItemStack {
        @Override public boolean isEmpty(){return false;}
        @Override public ItemStack clone(){return new SavedKitItem();}
    }

    @Test void generatedFloorPoolsPersistAndStayIndependentDuringRotation() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        var kits=ConfigTest.resource("kits.yml");
        var edit=new AdminKitDraft(new ItemStack[41]);
        edit.loadMatchSettings(config,kits,"sword");
        var floors=OverworldMap.floorIds();
        assertEquals(List.of("ow-128-flat-plains","ow-128-flat-mushroom_fields"),floors);
        edit.soloPool=AdminKitDraft.Pool.DEFAULT.cycle(false,true);
        edit.duoPool=AdminKitDraft.Pool.DEFAULT.cycle(true,true);
        edit.disabledSoloMaps.add(floors.getFirst());
        edit.disabledDuoMaps.add(floors.getLast());
        edit.saveMatchSettings(kits);
        var restored=new YamlConfiguration();
        restored.loadFromString(kits.saveToString());
        var reopened=new AdminKitDraft(new ItemStack[41]);
        reopened.loadMatchSettings(config,restored,"sword");
        assertEquals(edit.disabledSoloMaps,reopened.disabledSoloMaps);
        assertEquals(edit.disabledDuoMaps,reopened.disabledDuoMaps);
        for(boolean duo:List.of(false,true)){
            assertSame(AdminKitDraft.Pool.FLOOR,AdminKitDraft.Pool.read(restored,"sword",duo));
            var pool=MatchFlow.filterQueueMaps(restored,"sword",floors,duo);
            String only=duo?floors.getFirst():floors.getLast();
            assertEquals(List.of(only),pool);
            assertFalse(reopened.canDisable(only,floors,duo?reopened.disabledDuoMaps:reopened.disabledSoloMaps));
            var match=room("sword",0);
            match.duo=duo;
            match.teamSize=duo?2:1;
            match.anyMap=true;
            MatchFlow.assignMatchMap(match,only,config,presets,restored);
            assertNull(Games.largeMode(match));
            assertTrue(match.build);
            assertEquals("",match.preset);
            MatchFlow.rotateRound(match,pool);
            assertEquals(only,match.map);
            MatchFlow.rotateRound(match,floors);
            assertNotEquals(only,match.map);
            assertTrue(match.build);
            assertEquals("",match.preset);
            assertThrows(IllegalArgumentException.class,()->MatchFlow.rotateRound(match,List.of("r06")));
        }
        reopened.resetMatchSettings();
        reopened.saveMatchSettings(restored);
        for(boolean duo:List.of(false,true)){
            assertSame(AdminKitDraft.Pool.DEFAULT,AdminKitDraft.Pool.read(restored,"sword",duo));
            assertTrue(AdminKitDraft.blocked(restored,"sword",duo).isEmpty());
        }
    }

    @Test void navigationRetainsTheActualEntryAcrossEditsAndNeverLeaksToANewVisit(){
        var visits=new java.util.ArrayList<String>();
        var initial=new ArenaLobby.Choice(1,"sword","",null,false).returningTo(()->visits.add("queue"));
        var edited=initial.kit("vanilla").map(OverworldMap.floorIds().getFirst())
                .target(UUID.randomUUID()).splash(false).bounce(false).wins(2).free(true)
                .healthDisplay(true).pvp(PvpRules.defaults());
        assertTrue(edited.vanilla());
        edited.leave(()->visits.add("home"));
        new ArenaLobby.Choice(1,"sword","",null,false).leave(()->visits.add("home"));
        assertEquals(List.of("queue","home"),visits);
        for(int mode=0;mode<3;mode++){
            var crystal=new ArenaLobby.Choice(mode,"vanilla","",null,false);
            assertTrue(crystal.vanilla());
            assertFalse(crystal.kit("sword").free());
        }
    }

    @Test void oldStudioDecorationsCannotHideTheQueueCornerOrLayoutSwitch() throws Exception {
        var order=java.util.stream.IntStream.range(0,54).toArray();
        Studio.alignSpecial(order);
        Studio.alignSpecial(order);
        assertEquals(31,order[8]);
        assertEquals(54,java.util.Arrays.stream(order).distinct().count());
        var style=new YamlConfiguration();
        style.set("decoration",true);
        for(String id:List.of("arena-settings-queue","arena-special","layout-edit")){
            var page=new Menus.Page(UUID.randomUUID(),id);
            for(int slot:id.equals("arena-settings-queue")?List.of(0,29,31):List.of(8)){
                assertNull(Studio.pageSlotSettings(page,slot,style,true));
                assertSame(style,Studio.pageSlotSettings(page,slot,style,false));
            }
        }
        var menu=ConfigTest.resource("menus/main.yml");
        var rules=menu.getConfigurationSection("pvp.rule-layout");
        var cells=new java.util.HashSet<Integer>();
        for(String key:menu.getConfigurationSection("pvp.fields").getKeys(false))if(PvpMenu.matchRule(key)){
            assertTrue(rules.isInt(key));
            assertTrue(cells.add(rules.getInt(key)));
            assertTrue(rules.getInt(key)>=9&&rules.getInt(key)<27);
        }
        assertEquals(7,cells.size());
        assertEquals(31,rules.getInt("back"));
        assertEquals(36,ConfigTest.resource("menus/studio.yml").getInt("pages.arena-match-rules.size"));
    }

    @Test void savedMapTypesAndWinsApplyToQueueAndSurviveRotation() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        var kits=ConfigTest.resource("kits.yml");
        var edit=new AdminKitDraft(new ItemStack[41]);
        edit.loadMatchSettings(config,kits,"sword");
        edit.soloPool=AdminKitDraft.Pool.CRYSTAL;
        edit.duoPool=AdminKitDraft.Pool.MACE;
        edit.wins=7;
        edit.saveMatchSettings(kits);
        for(boolean duo:List.of(false,true)){
            var match=room("sword",0);
            match.duo=duo;
            match.anyMap=true;
            var pool=duo?Games.LargeMode.MACE:Games.LargeMode.CRYSTAL;
            MatchFlow.assignMatchMap(match,pool.maps.getFirst(),config,presets,kits);
            assertSame(pool,Games.largeMode(match));
            assertEquals(7,match.roundsToWin);
            MatchFlow.rotateRound(match,pool.maps);
            assertNotEquals(pool.maps.getFirst(),match.map);
            assertEquals(pool.preset(match.map),match.preset);
            assertEquals(7,match.roundsToWin);
        }
        var monsters=room("sword",4);
        MatchFlow.assignMatchMap(monsters,"r06",config,presets,kits);
        assertEquals(1,monsters.roundsToWin);
        assertNull(Games.largeMode(monsters));
    }

    @Test void monsterMatchesDefaultToOneWinEvenWithCustomKitTargets() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        for(String kit:List.of("sword","axe","vanilla","smp","cart","spearmace","flash")){
            assertTrue(MatchFlow.supports(4,kit));
            var encounter=room(kit,4);
            encounter.kit=kit.equals("vanilla")?"crystal":kit;
            config.set("duels.kit-rounds-to-win."+kit,7);
            MatchFlow.assignMap(encounter,"c01",config,presets);
            assertEquals(1,encounter.roundsToWin,kit);
        }
    }

    @Test void queueBarUsesTheItemAtlasAndSeparatesEachIconFromItsLabel() throws Exception {
        var menus=ConfigTest.resource("menus/main.yml");
        for(String id:menus.getConfigurationSection("arena.kits").getKeys(false)){
            var key=net.kyori.adventure.key.Key.key(menus.getString("arena.kits."+id+".material").toLowerCase(java.util.Locale.ROOT));
            if(id.equals("flash")) assertEquals("minecraft:red_banner",key.asString());
            else if(id.equals(BedWars.KIT))assertEquals("minecraft:block/red_wool",QueueSprites.sprite(key).sprite().asString());
            else assertTrue(QueueSprites.hasItemTexture(key),id);
        }
        assertFalse(QueueSprites.hasItemTexture(net.kyori.adventure.key.Key.key("red_banner")));
        assertTrue(QueueSprites.hasItemTexture(net.kyori.adventure.key.Key.key(menus.getString("arena.flash-options.standard.material").toLowerCase(java.util.Locale.ROOT))));
        var text=new Text(null);
        var spear=MatchFlow.queueLabel(net.kyori.adventure.key.Key.key("netherite_spear"),text.parse("矛锤"));
        var sword=MatchFlow.queueLabel(net.kyori.adventure.key.Key.key("diamond_sword"),text.parse("剑术"));
        var sprite=(net.kyori.adventure.text.object.SpriteObjectContents)((net.kyori.adventure.text.ObjectComponent)spear).contents();
        assertEquals("minecraft:items",sprite.atlas().asString());
        assertEquals("minecraft:item/netherite_spear",sprite.sprite().asString());
        var bar=MatchFlow.queueStatus(text.parse("&a正在匹配 &8· &f{kits}"),List.of(spear,sword));
        var plain=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(bar);
        assertTrue(plain.contains(" 矛锤 · ")&&plain.endsWith(" 剑术")&&!plain.contains("{kits}"),plain);
    }
    @Test void flashQueueUsesTheTntBlockFaceAndKeepsAllSixOtherItemSprites() throws Exception {
        var menus=ConfigTest.resource("menus/main.yml");
        var flash=ConfigTest.resource("flash.yml");
        var expected=Map.of("standard","diamond_axe","hunter-normal","diamond_sword",
                "hunter-tank","netherite_chestplate","hunter-mace","mace","hunter-explosive","tnt",
                "prey-mace","wind_charge","prey-runner","ender_pearl");
        assertEquals(expected.keySet(),menus.getConfigurationSection("arena.flash-options").getKeys(false));
        for(String id:FlashRules.LOADOUTS){
            var model=Key.key(menus.getString("arena.flash-options."+id+".material").toLowerCase(java.util.Locale.ROOT));
            assertEquals(expected.get(id),model.value(),id);
            assertTrue(QueueSprites.supported(model),id);
            var name=Component.text(flash.getString("loadouts."+id+".name"));
            var label=(ObjectComponent)MatchFlow.queueLabel(model,name);
            var sprite=(SpriteObjectContents)label.contents();
            boolean tnt=id.equals("hunter-explosive");
            assertEquals(tnt?"minecraft:blocks":"minecraft:items",sprite.atlas().asString(),id);
            assertEquals(tnt?"minecraft:block/tnt_side":"minecraft:item/"+expected.get(id),sprite.sprite().asString(),id);
            assertEquals(List.of(Component.space(),name),label.children(),id);
        }
    }
    @Test void unsupportedQueueModelsNeverBecomeMissingItemSprites(){
        assertFalse(QueueSprites.hasItemTexture(Key.key("tnt")));
        for(var model:List.of(Key.key("red_banner"),Key.key("custom:tnt"),Key.key("custom:diamond_axe"))){
            assertFalse(QueueSprites.supported(model));
            var sprite=QueueSprites.sprite(model);
            assertEquals("minecraft:items",sprite.atlas().asString());
            assertEquals("minecraft:item/paper",sprite.sprite().asString());
        }
    }
    @Test void everyKitHasAnIndependentWinTargetAndMapChangesDoNotResetIt() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        var kits=List.of("axe","sword","uhc","mace","spearmace","pot","neth","vanilla","cart","smp","flash","legacy-uhc");
        int[] wins={3,2,2,1,1,2,2,3,2,2,1,3};
        for(int i=0;i<wins.length;i++){
            var key=kits.get(i);
            assertEquals(wins[i],MatchFlow.defaultWins(config,key),key);
            var room=room(key,1);
            room.kit=key.equals("vanilla")?"crystal":key;
            boolean large=key.equals("vanilla")||key.equals("cart");
            MatchFlow.assignMap(room,large?"c01":"r06",config,presets);
            assertEquals(wins[i],room.roundsToWin,key);
            room.anyMap=true;
            room.roundsToWin=7;
            MatchFlow.rotateRound(room,large?List.of("c01","c02"):List.of("r06","r09"));
            assertEquals(7,room.roundsToWin,key);
        }
    }
    @Test void duelWinChoicePersistsUntilResetAndInvitationSurvivesReload() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var initial=new ArenaLobby.Choice(1,"axe","",UUID.randomUUID(),false);
        assertEquals(3,initial.effectiveWins(config));
        assertEquals(1,initial.kit("mace").effectiveWins(config));
        var manual=initial.wins(99).kit("vanilla").free(true).map("c01").splash(false).bounce(true).target(UUID.randomUUID());
        assertEquals(99,manual.effectiveWins(config));
        assertThrows(IllegalArgumentException.class,()->manual.wins(100));
        assertThrows(IllegalArgumentException.class,()->manual.wins(-1));
        var reset=manual.wins(0);
        var frozen=reset.wins(reset.effectiveWins(config));
        config.set("duels.kit-rounds-to-win.vanilla",1);
        assertEquals(1,reset.effectiveWins(config));
        assertEquals(3,frozen.effectiveWins(config));
    }
    private static Room room(String key,int mode){
        Room room=new Room("match",UUID.randomUUID(),false,new YamlConfiguration());
        room.matchMode=mode;
        room.matchKey=key;
        room.teams=2;
        room.teamSize=mode==2?2:1;
        room.map="r06";
        for(int index=0;index<room.teamSize;index++)room.members.put(UUID.randomUUID(),0);
        return room;
    }

    @Test void allKitPermissionsAndAliasesResolveToShippedNodes()throws Exception{
        var descriptor=ConfigTest.resource("plugin.yml");
        assertEquals(18, Loadouts.KITS.size());
        assertFalse(Loadouts.KITS.stream().anyMatch(Loadouts::retired));
        for(String kit:Loadouts.KITS){
            String node=MatchFlow.permission(kit);
            assertTrue(descriptor.getBoolean("permissions."+node+".default"),node);
            assertEquals(node,Games.permission(room(kit,0)));
        }
        assertEquals("arena.duel.crystal",MatchFlow.permission("Vanilla"));
        assertEquals("vanilla",MatchFlow.key("CRYSTAL"));
        assertThrows(IllegalArgumentException.class,()->MatchFlow.permission("hop"));
        assertThrows(IllegalArgumentException.class,()->MatchFlow.key("owner-special"));
    }

    @Test void onlySupportedEntrypointsCanRequestEachKit(){
        for(String key:Loadouts.KITS){
            assertEquals(!key.equals("team"),MatchFlow.supports(0,key));
            assertEquals(!key.equals("team"),MatchFlow.supports(1,key));
            assertEquals(!key.equals("team")&&!BedWars.kit(key),MatchFlow.supports(2,key));
            assertFalse(MatchFlow.supports(3,key),key);
            boolean monsters=!key.equals("team")&&!BedWars.kit(key)&&!LegacyKits.contains(key)&&!Loadouts.fixedMatch(key);
            assertEquals(monsters,MatchFlow.supports(4,key),key);
            for(int mode:List.of(0,1,2,4))assertEquals(key.equals("vanilla"),MatchFlow.supportsFree(mode,key),key+" mode="+mode);
            assertFalse(MatchFlow.supportsFree(3,key));
        }
        assertThrows(IllegalArgumentException.class,()->new ArenaLobby.Choice(3,"sword","",null,false));
        assertEquals("",MatchFlow.requestedMap(3,"r06"));
        assertFalse(MatchFlow.supportsFree(5,"vanilla"));
        assertFalse(MatchFlow.supports(5,"sword"));
        assertFalse(MatchFlow.supports(0,"unknown"));
    }

    @Test void queueAdmissionSeparatesOnlyKitsAndModes(){
        for(String key:Loadouts.KITS){
            int mode=key.equals("team")?2:0;
            Room r=room(key,mode);
            for(String candidate:Loadouts.KITS)assertEquals(mode==0&&key.equals(candidate),MatchFlow.accepts(r,mode,candidate));
            for(int other:new int[]{0,1,2,3,4})assertEquals(mode==0&&mode==other,MatchFlow.accepts(r,other,key));
            r.members.put(UUID.randomUUID(),1);
            assertFalse(MatchFlow.accepts(r,mode,key));
        }
        assertEquals("c04",MatchFlow.requestedMap(1," C04 "));
        for(String map:List.of("","random","AUTO","*"))assertEquals("",MatchFlow.requestedMap(1,map));
        assertEquals("",MatchFlow.requestedMap(1,null));
    }

    @Test void fixedMapChoicesAreSharedByPrivateModesButNeverByPublicMatchmaking() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        String worldMap=new OverworldMap(128,"plains").id();
        assertEquals("",MatchFlow.requestedMap(0,"c04"));
        assertEquals("",MatchFlow.requestedMap(0,worldMap));
        for(int mode:new int[]{1,2,4}){
            for(String id:List.of("r06","m02","c04",worldMap)){
                assertEquals(id,MatchFlow.requestedMap(mode," "+id.toUpperCase(java.util.Locale.ROOT)+" "));
                var match=room("sword",mode);
                match.anyMap=false;
                MatchFlow.assignMap(match,id,config,presets);
                assertEquals(id,match.map);
                var pool=Games.LargeMode.fromMap(id);
                assertEquals(pool,Games.largeMode(match));
                assertEquals(pool==null?"":pool.preset(id),match.preset);
                assertEquals(id.equals("c04")||id.equals(worldMap),match.build);
                match.roundsToWin=7;
                MatchFlow.rotateRound(match,List.of("r09","r11"));
                assertEquals(id,match.map);
                assertEquals(7,match.roundsToWin);
                assertEquals("sword",Games.layoutKey(match));
            }
            for(String auto:List.of("","random","AUTO","*"))assertEquals("",MatchFlow.requestedMap(mode,auto));
        }
    }

    @Test void customPublishedMapsCanUseEitherStaticCategory(){
        var geometry=new YamlConfiguration();
        assertFalse(MatchFlow.largeMap("owner-court",geometry));
        geometry.set("shape","rectangle");
        assertFalse(MatchFlow.largeMap("rt01",geometry));
        assertTrue(MatchFlow.largeMap("bd01",geometry));
        geometry.set("shape","square");
        assertTrue(MatchFlow.largeMap("owner-court",geometry));
        assertTrue(MatchFlow.largeMap("sq01",geometry));
        assertTrue(MatchFlow.largeMap("sc01",geometry));
        assertTrue(MatchFlow.largeMap("c04",null));
        assertTrue(MatchFlow.largeMap("m01",null));
        assertFalse(MatchFlow.largeMap("r06",null));
    }

    @Test void bedWarsHasTwoIndependentSoloQueuesAndTheCommonLegacyPermission(){
        var fighter=UUID.randomUUID();
        var activity=MatchFlow.activity(List.of(live(BedWars.KIT,0),live(BedWars.ITEMS,1)),Map.of(
                BedWars.KIT,Set.of(fighter),BedWars.ITEMS,Set.of(fighter,UUID.randomUUID()),
                "duo:"+BedWars.KIT,Set.of(fighter)),id->true);
        assertEquals(new MatchFlow.Counts(2,1),activity.counts(List.of(BedWars.KIT)));
        assertEquals(new MatchFlow.Counts(2,2),activity.counts(List.of(BedWars.ITEMS)));
        assertEquals(new MatchFlow.Counts(0,0),activity.counts(List.of("duo:"+BedWars.KIT)));
        for(String key:List.of(BedWars.KIT,BedWars.ITEMS)){
            assertEquals("arena.duel."+key,MatchFlow.queuePermission(key));
            assertEquals("arena.duel."+key,Games.permission(room(key,1)));
            assertEquals("bedwars",MatchFlow.mapGroup(key));
            assertFalse(MatchFlow.supportsDuo(key));
            assertThrows(IllegalArgumentException.class,()->new MatchFlow(null).toggleDuo(null,key));
            for(int mode=0;mode<=4;mode++){
                assertEquals(mode==0||mode==1,MatchFlow.supports(mode,key));
                assertFalse(MatchFlow.supportsFree(mode,key));
            }
        }
        assertTrue(MatchFlow.supportsDuo("legacy"));
    }

    @Test void versionsShareMapsButNeverShareTicketsOrActivity()throws Exception{
        var ids=List.of("bedwars","bedwars-items","legacy-bedwars","legacy-bedwars-items");
        var config=ConfigTest.resource("config.yml");
        for(String id:ids){
            assertEquals(1,MatchFlow.defaultWins(config,id));
            var host=room(id,0);
            host.map="bd01";
            var activity=MatchFlow.activity(List.of(live(id,0)),Map.of(id,Set.of(UUID.randomUUID())),i->true);
            for(String key:ids){
                assertEquals(id.equals(key),MatchFlow.accepts(host,0,key),id+" vs "+key);
                assertEquals(id.equals(key)?new MatchFlow.Counts(2,1):new MatchFlow.Counts(0,0),activity.counts(List.of(key)));
            }
        }
    }

    @Test void bedWarsAcceptsOneHostDuringAdmissionThenRequiresOpposingSoloHumans(){
        var host=room(BedWars.KIT,0);
        host.map="bd01";
        assertTrue(MatchFlow.bedWarsLineup(host,id->true));
        assertFalse(MatchFlow.accepts(host,0,BedWars.ITEMS));
        host.state=Room.State.COUNTDOWN;
        assertFalse(MatchFlow.bedWarsLineup(host,id->true));
        var guest=UUID.randomUUID();
        host.members.put(guest,0);
        assertFalse(MatchFlow.bedWarsLineup(host,id->true));
        host.members.put(guest,1);
        assertTrue(MatchFlow.bedWarsLineup(host,id->true));
        assertFalse(MatchFlow.bedWarsLineup(host,id->!id.equals(guest)));
        host.duo=true;
        assertFalse(MatchFlow.bedWarsLineup(host,id->true));
        host.duo=false;
        host.matchMode=1;
        assertTrue(MatchFlow.bedWarsLineup(host,id->true));
        host.matchMode=2;
        assertFalse(MatchFlow.bedWarsLineup(host,id->true));
    }

    @Test void islandPoolRequiresBothPublicationAndExplicitConfiguration(){
        var config=new YamlConfiguration();
        assertTrue(MatchFlow.bedWarsMaps(config,id->true).isEmpty());
        config.set("duels.bedwars-maps",List.of("bd01","r06","bd02","bd01","m01","bd03"));
        var published=Set.of("bd01","bd03","bd04","r06","m01");
        var pool=MatchFlow.bedWarsMaps(config,published::contains);
        assertEquals(List.of("bd01","bd03"),pool);
        var kits=new YamlConfiguration();
        kits.set("admin-disabled-maps.bedwars.solo",List.of("bd03"));
        assertEquals(List.of("bd01"),MatchFlow.filterQueueMaps(kits,BedWars.KIT,pool,false));
        assertEquals(pool,MatchFlow.filterQueueMaps(kits,BedWars.ITEMS,pool,false));
    }

    @Test void mapPickerCountsAllCourtsWithoutChangingCombatGeometry()throws Exception{
        var bounds=ConfigTest.resource("config.yml").getConfigurationSection("duels.boundaries");
        for(String id:ArenaMapRotationTest.COURTS)
            assertEquals("medium",MatchFlow.mapCategory(id,bounds.getConfigurationSection(id)),id);
        for(String id:ArenaMapRotationTest.ROUND_IDS)
            assertEquals("small",MatchFlow.mapCategory(id,bounds.getConfigurationSection(id)),id);
        for(String id:List.of("m01","c01","bd01"))
            assertEquals("large",MatchFlow.mapCategory(id,bounds.getConfigurationSection(id)),id);
        var menu=ConfigTest.resource("menus/main.yml");
        assertFalse(menu.getString("arena.mixed-map-shape","").isBlank());
        assertFalse(menu.getStringList("pvp.categories.rules.bedwars-lore").toString().contains("合成"));
    }

    @Test void bedWarsMapIsolationAndBuildPolicySurviveFixedChoicesAndRotation(){
        var config=new YamlConfiguration();
        var presets=new YamlConfiguration();
        var kits=new YamlConfiguration();
        var flow=new MatchFlow(null);
        for(String key:List.of(BedWars.KIT,BedWars.ITEMS)){
            kits.set("admin-map-type."+key+".solo","FLOOR");
            kits.set("admin-rounds-to-win."+key,5);
            var match=room(key,0);
            match.anyMap=true;
            var custom=PvpRules.defaults().withPlacing(false).withMining(false).withPlayerDropChance(100)
                    .withCrafting(true).withStartFood(12);
            match.pvp=custom;
            MatchFlow.assignMatchMap(match,"bd01",config,presets,kits);
            var required=custom.withCrafting(false).withPlacing(true).withMining(true).withPlayerDropChance(0);
            assertEquals(required,match.pvp);
            assertSame(AdminKitDraft.Pool.DEFAULT,match.queuePool);
            assertNull(Games.largeMode(match));
            assertTrue(match.build);
            assertTrue(match.preset.isEmpty());
            MatchFlow.rotateRound(match,List.of("bd01","bd02"));
            assertEquals("bd02",match.map);
            assertTrue(match.build);
            assertEquals(5,match.roundsToWin);
            assertTrue(flow.maps(key,true).isEmpty());
            assertTrue(flow.selectableMaps(key,"small").isEmpty());
            assertTrue(flow.selectableMaps(key,"medium").isEmpty());
            for(String id:List.of("r06","m01","c03","rt01","sq01",OverworldMap.floorIds().getFirst())){
                assertFalse(flow.mapAvailable(null,key,id));
                assertThrows(IllegalArgumentException.class,()->flow.validateMapChoice(null,key,id,false));
                assertThrows(IllegalArgumentException.class,()->MatchFlow.rotateRound(match,List.of(id)));
                assertEquals("bd02",match.map);
            }
            var fixed=room(key,1);
            fixed.pvp=custom;
            MatchFlow.assignMap(fixed,"bd01",config,presets);
            assertEquals(required,fixed.pvp);
            MatchFlow.rotateRound(fixed,List.of("bd02"));
            assertEquals("bd01",fixed.map);
            assertTrue(fixed.build);
        }
        for(String key:List.of("legacy","sword","vanilla","mace","uhc")){
            assertFalse(flow.mapAvailable(null,key,"bd01"));
            assertThrows(IllegalArgumentException.class,()->MatchFlow.assignMap(room(key,1),"bd01",config,presets));
        }
    }

    @Test void legacyRoomAndAcceptedMatchCannotBeRecaptured(){
        var games=new Games(null);
        var r=room("sword",0);
        assertFalse(Games.publicTeam(r));
        assertThrows(IllegalArgumentException.class,()->games.join(null,r));
        assertThrows(IllegalArgumentException.class,()->games.applyPreset(r,"team_r06"));
        assertThrows(IllegalArgumentException.class,()->games.validateForPreset(r));
        for(var state:Room.State.values()){
            r.state=state;
            assertEquals(state==Room.State.WAITING,MatchFlow.accepts(r,0,"sword"));
        }
        r.state=Room.State.WAITING;r.matchMode=-1;
        assertFalse(MatchFlow.accepts(r,0,"sword"));
    }

    @Test void countsOnlyPresentFightersInHumanRoundsThatHaveStarted(){
        var active=live("sword",1);
        var starting=live("sword",0);
        starting.preparation=new RoundReady();
        var copying=live("sword",0);
        copying.state=Room.State.COPYING;
        var encounter=live("sword",4);
        encounter.monsters=new FlashMonsterPlan(Map.of(org.bukkit.entity.EntityType.ZOMBIE,2),0);
        UUID spectator=UUID.randomUUID();
        active.spectators.add(spectator);
        active.alive.add(spectator);
        UUID queued=UUID.randomUUID();
        var rooms=List.of(active,starting,copying,encounter);
        var activity=MatchFlow.activity(rooms,Map.of("sword",Set.of(queued)),id->true);
        assertEquals(new MatchFlow.Counts(2,1),activity.counts(List.of("sword")));
        assertEquals(new MatchFlow.Counts(0,0),activity.counts(List.of("smp")));

        UUID disconnected=active.members.lastEntry().getKey();
        activity=MatchFlow.activity(rooms,Map.of(),id->!disconnected.equals(id));
        assertEquals(new MatchFlow.Counts(1,0),activity.counts(List.of("sword")));
        active.state=Room.State.RESETTING;
        activity=MatchFlow.activity(rooms,Map.of(),id->true);
        assertEquals(new MatchFlow.Counts(0,0),activity.counts(List.of("sword")));
    }

    @Test void retiredFlashKitsNeverContributeToQueueStatistics(){
        UUID shared=UUID.randomUUID(),onlyArsenal=UUID.randomUUID();
        var standard=live("flash",0);
        var arsenal=live("flash-arsenal",1);
        var heavy=live("flash-mace",0);
        var activity=MatchFlow.activity(List.of(standard,arsenal,heavy),Map.of(
                "flash",Set.of(shared),"flash-arsenal",Set.of(shared,onlyArsenal)),id->true);
        assertEquals(new MatchFlow.Counts(2,1),activity.counts(List.of("flash")));
        assertEquals(new MatchFlow.Counts(0,0),activity.counts(List.of("flash-arsenal")));
        assertEquals(new MatchFlow.Counts(0,0),activity.counts(List.of("flash-mace")));
        assertEquals(new MatchFlow.Counts(2,1),activity.counts(List.of("flash","flash-arsenal","flash-mace")));
    }

    @Test void duoQueueAndDuoMatchUseIndependentKitStatistics(){
        UUID duoQueueA=UUID.randomUUID(),duoQueueB=UUID.randomUUID();
        var solo=live("axe",0);
        var duo=live("axe",0);
        duo.duo=true;
        var tickets=Map.of("axe",Set.of(duoQueueA),"duo:axe",Set.of(duoQueueA,duoQueueB));
        var activity=MatchFlow.activity(List.of(solo,duo),tickets,id->true);
        assertEquals(new MatchFlow.Counts(2,1),activity.counts(List.of("axe")));
        assertEquals(new MatchFlow.Counts(2,2),activity.counts(List.of("duo:axe")));

        activity=MatchFlow.activity(List.of(duo),Map.of(),id->true);
        assertEquals(new MatchFlow.Counts(2,0),activity.counts(List.of("duo:axe")));
        assertEquals(new MatchFlow.Counts(0,0),activity.counts(List.of("axe")));
    }

    @Test void withdrawingCustomKitInvalidatesSoloAndDuoTicketsWithoutDisturbingOtherKits(){
        String kit="owner-queue-kit";
        var config=new YamlConfiguration();
        config.set("kits."+kit+".items",List.of(new SavedKitItem()));
        var first=UUID.randomUUID();
        var second=UUID.randomUUID();
        var pending=Map.of(kit,Set.of(first),"duo:"+kit,Set.of(first,second),"sword",Set.of(first));
        try{
            Loadouts.publish(config);
            assertEquals("arena.duel.custom",MatchFlow.queuePermission(kit));
            var published=MatchFlow.activity(List.of(live("sword",0)),pending,id->true);
            assertEquals(new MatchFlow.Counts(0,1),published.counts(List.of(kit)));
            assertEquals(new MatchFlow.Counts(0,2),published.counts(List.of("duo:"+kit)));

            config.set("kits."+kit+".arena-playable",false);
            Loadouts.publish(config);
            assertNull(MatchFlow.queuePermission(kit));
            assertNull(MatchFlow.queuePermission("team"));
            assertEquals("arena.duel.sword",MatchFlow.queuePermission("sword"));
            var withdrawn=MatchFlow.activity(List.of(live("sword",0)),pending,id->true);
            assertEquals(new MatchFlow.Counts(0,0),withdrawn.counts(List.of(kit,"duo:"+kit)));
            assertEquals(new MatchFlow.Counts(2,1),withdrawn.counts(List.of("sword")));
        }finally{
            Loadouts.publish(new YamlConfiguration());
        }
    }

    @Test void retiredKitCannotBeReopenedByAlias(){
        for(String key:List.of("hop","hoplite","HOP","Hoplite","custom:hop","duo:hoplite")){
            for(int mode=0;mode<=4;mode++)assertFalse(MatchFlow.supports(mode,key));
            assertThrows(IllegalArgumentException.class,()->MatchFlow.key(key));
        }
    }

    private static Room live(String kit,int mode){
        Room room=room(kit,mode);
        room.state=Room.State.PLAYING;
        room.members.put(UUID.randomUUID(),1);
        room.alive.addAll(room.members.keySet());
        return room;
    }

    @Test void personalLayoutsNeverOverrideCustomSuppliesOrInvitationSnapshots(){
        var r=room("",-1);
        for(String kit:List.of("axe","uhc","pot","neth","smp","mace","team","crystal")){
            r.kit=kit;
            assertEquals(MatchFlow.key(kit),Games.layoutKey(r));
            r.customKit=new org.bukkit.inventory.ItemStack[41];
            assertTrue(Games.layoutKey(r).isEmpty());
            r.customKit=null;
        }
        r.kit="owner-special";
        assertTrue(Games.layoutKey(r).isEmpty());
        r.duel=Room.Duel.FLASH;r.flashLoadout="arsenal";
        assertTrue(Games.layoutKey(r).isEmpty());
        r.flashLoadout="standard";
        assertEquals("flash",Games.layoutKey(r));
        r.matchMode=1;r.matchKey="flash";assertEquals("flash",Games.layoutKey(r));
    }

    @Test void everyPublishedPresetRetainsItsModeBuildingPolicyAndTimer()throws Exception{
        var defaults=ConfigTest.resource("config.yml");
        var presets=ConfigTest.resource("presets.yml");
        for(var pool:Games.LargeMode.values()){
            var r=room(MatchFlow.key(pool.kit),0);
            r.kit=pool.kit;
            for(String map:pool.maps){
                MatchFlow.assignMap(r,map,defaults,presets);
                assertEquals(pool.preset(map),r.preset);
                assertEquals(map,r.map);
                assertEquals(pool.build,r.build);
                assertTrue(Games.compatibleMap(r.duel,r.kit,r.map,r.build));
                assertEquals(pool==Games.LargeMode.CRYSTAL?3:1,r.roundsToWin);
                assertEquals(1800,r.roundSeconds);
            }
        }
        for(String id:defaults.getStringList("duels.map-pool")){
            var team=room("team",-1); // Legacy custom preset, outside managed team matchmaking.
            MatchFlow.assignMap(team,id,defaults,presets);
            assertEquals("team_"+id,team.preset);
            assertEquals(1800,team.roundSeconds);
            assertFalse(team.build);
            var duel=room("sword",1);
            MatchFlow.assignMap(duel,id,defaults,presets);
            assertEquals(1800,duel.roundSeconds);
            assertTrue(duel.preset.isEmpty());
            assertFalse(duel.build);
        }
    }
    @Test void uhcCanBuildAndUseBucketsAboveEveryRoundFloorButNeverOutsideIt()throws Exception{
        var defaults=ConfigTest.resource("config.yml");
        var maps=ConfigTest.resource("maps.yml");
        var presets=ConfigTest.resource("presets.yml");
        for(String id:defaults.getStringList("duels.map-pool")){
            var geometry=defaults.getConfigurationSection("duels.boundaries."+id);
            var uhc=room("uhc",1);
            MatchFlow.assignMap(uhc,id,defaults,presets);
            for(int team=0;team<2;team++)uhc.matchSpawns.put(team,maps.getDoubleList("maps."+id+".published-spawns."+team));
            var playable=Duels.matchBounds(uhc,geometry,-64,320);
            assertTrue(uhc.build);
            assertTrue(playable.editable(0,64,0),id);
            assertTrue(playable.editable(24,64,0),id);
            assertFalse(playable.editable(0,63,0),id);
            assertFalse(playable.editable(0,320,0),id);
            if(playable.square()){
                int depth="rectangle".equalsIgnoreCase(geometry.getString("shape"))?36:48;
                assertTrue(playable.editable(-48,64,-depth),id);
                assertTrue(playable.editable(47,64,depth-1),id);
                assertFalse(playable.editable(-49,64,0),id);
                assertFalse(playable.editable(0,64,depth),id);
            }else{
                assertFalse(playable.editable(-25,64,0),id);
                assertFalse(playable.editable(18,64,-18),id);
            }
            // Visiting the same template in sword mode still uses its original build lock.
            assertFalse(Duels.matchBounds(room("sword",1),geometry,-64,320).editable(0,64,0));
            assertFalse(ArenaBounds.read(geometry,-64,320).buildEnabled());
            uhc.matchSpawns.put(1,List.of(.5,68.,.5,0.,0.));
            assertFalse(Duels.matchBounds(uhc,geometry,-64,320).editable(0,67,0));
            assertThrows(IllegalArgumentException.class,()->Duels.matchBounds(uhc,null,-64,320));
        }
        assertFalse(Duels.uhcGeometry(defaults.getConfigurationSection("duels.boundaries.c01")));
    }
}

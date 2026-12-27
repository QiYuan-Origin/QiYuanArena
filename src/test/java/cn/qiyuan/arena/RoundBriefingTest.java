package cn.qiyuan.arena;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoundBriefingTest {
    private final Room room=new Room("qa",UUID.randomUUID(),false,new YamlConfiguration());
    private final Text text=new Text(null);
    private static String plain(Component value){return PlainTextComponentSerializer.plainText().serialize(value);}
    private static int heads(Component value){
        return (value instanceof ObjectComponent?1:0)+value.children().stream().mapToInt(RoundBriefingTest::heads).sum();
    }
    private static RoundBriefing.Fighter person(int team,String name){
        return person(team,name,false,false);
    }
    private static RoundBriefing.Fighter person(int team,String name,boolean totems,boolean carts){
        UUID id=UUID.randomUUID();
        return new RoundBriefing.Fighter(id,team,name,Component.object(ObjectContents.playerHead(id)),totems,carts);
    }
    private Component compose(List<RoundBriefing.Fighter> fighters)throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        return RoundBriefing.compose(room,fighters,"剑术 · Sword","R06 · 天际环场",text,
                key->messages.getString("round-intro."+key));
    }
    @Test void teamColorOnlyAppliesToTheNameAndNeverReformatsUserText(){
        String raw="&c右键 红队 {player} {message}";
        Component template=text.parse("&f{player} &7: &f{message}");
        for(int i=0;i<8;i++){
            String name="Alex";
            Component value=Text.chat(template,Text.teamName(name,i),Component.text(raw));
            assertEquals(name+" : "+raw,plain(value));
            String encoded=LegacyComponentSerializer.legacySection().serialize(value);
            assertTrue(encoded.contains("§"+Room.color(i).charAt(1)+name),encoded);
            assertTrue(encoded.endsWith("§f"+raw),encoded);
        }
        assertEquals(NamedTextColor.RED,Text.teamName("Red",0).color());
        assertEquals(NamedTextColor.BLUE,Text.teamName("Blue",1).color());
    }
    @Test void clearingTeamsRestoresLobbyFormattingAndLeavesCapturedMessagesAlone(){
        UUID id=UUID.randomUUID();
        text.reloadChat("&f{player} &7: &f{message}",false);
        assertNull(text.chat(id,"Alex"));
        text.chatTeam(id,"Alex",1);
        var playing=text.chat(id,"Alex");
        assertNotNull(playing);
        assertNull(text.chat(UUID.randomUUID(),"Unrelated"));
        text.clearChatTeam(id);
        assertNull(text.chat(id,"Alex"));
        text.reloadChat("&f{player} &8> &f{message}",true);
        var lobby=text.chat(id,"Alex");
        assertNotNull(lobby);
        var body=Component.text("&c{player}");
        Component during=playing.render(null,Component.empty(),body,null);
        Component after=lobby.render(null,Component.empty(),body,null);
        assertEquals("Alex : &c{player}",plain(during));
        assertEquals("Alex > &c{player}",plain(after));
        assertTrue(LegacyComponentSerializer.legacySection().serialize(during).contains("§9Alex"));
        assertFalse(LegacyComponentSerializer.legacySection().serialize(after).contains("§9Alex"));
    }
    @Test void onlyCommittedRoundStartsCanAnnounceOnce(){
        room.generation=5;room.round=1;room.state=Room.State.COPYING;
        assertFalse(RoundBriefing.claim(room));
        room.state=Room.State.PLAYING;
        assertTrue(RoundBriefing.claim(room));
        assertFalse(RoundBriefing.claim(room));
        room.state=Room.State.RESETTING;
        assertFalse(RoundBriefing.claim(room));
        room.round++;room.generation++;room.state=Room.State.PLAYING;
        assertTrue(RoundBriefing.claim(room));
        assertFalse(RoundBriefing.claim(room));
    }
    @Test void oneVsOneShowsBothPortraitsActiveMapKitAndCurrentWins()throws Exception{
        room.round=3;room.wins.put(0,2);
        var card=compose(List.of(person(1,"Chris"),person(0,"Alex")));
        String content=plain(card);
        assertEquals(2,heads(card));
        assertTrue(content.contains("第 3 回合"),content);
        assertTrue(content.contains("Alex vs ")&&content.indexOf("Alex")<content.indexOf("Chris"),content);
        assertTrue(content.contains("2 : 0")&&content.contains("剑术 · Sword")&&content.contains("R06 · 天际环场"),content);
        assertFalse(content.contains("{"),content);
    }
    @Test void partyViewGroupsTeammatesAndScoreModeUsesPoints()throws Exception{
        room.round=1;room.mode=Room.Mode.SCORE;room.points.put(1,7);room.wins.put(0,3);
        var card=compose(List.of(person(0,"Alex"),person(1,"Bee"),person(0,"Chris"),person(1,"Dave")));
        String content=plain(card);
        assertEquals(4,heads(card));
        assertTrue(content.contains("红队")&&content.contains("蓝队"),content);
        assertTrue(content.indexOf("Chris")<content.indexOf("Bee"),content);
        assertTrue(content.contains("0 : 7"),content);
    }
    @Test void teamIntroAndResultIncludeEveryParticipant()throws Exception{
        var fighters=IntStream.range(0,12).mapToObj(i->person(i%2,"Fighter"+i)).toList();
        room.round=1;
        var intro=compose(fighters);
        assertEquals(fighters.size(),heads(intro));
        var stats=new java.util.HashMap<UUID,RoundBriefing.Stats>();
        for(var fighter:fighters)stats.put(fighter.id(),new RoundBriefing.Stats(20,0,0));
        var messages=ConfigTest.resource("messages.yml");
        var report=RoundBriefing.composeReport(room,fighters,stats,"剑术","M04",text,
                key->messages.getString("round-intro."+key),key->messages.getString("round-report."+key));
        assertEquals(fighters.size(),heads(report));
        for(var fighter:fighters)assertTrue(plain(report).contains(fighter.name()+" · 血量 10.0❤"));
    }
    @Test void onlyRoundsWithAStartingRosterCanReportOncePerGeneration(){
        room.round=1;room.generation=5;room.state=Room.State.PLAYING;
        assertFalse(RoundBriefing.claimEnd(room));
        room.roundFighters=List.of(person(0,"Alex"),person(1,"Bee"));
        room.state=Room.State.COPYING;
        assertFalse(RoundBriefing.claimEnd(room));
        room.state=Room.State.PLAYING;
        assertTrue(RoundBriefing.claimEnd(room));
        assertFalse(RoundBriefing.claimEnd(room));
        room.round++;room.generation++;room.state=Room.State.RESETTING;
        assertFalse(RoundBriefing.claimEnd(room));
        room.state=Room.State.PLAYING;
        assertTrue(RoundBriefing.claimEnd(room));
        assertFalse(RoundBriefing.claimEnd(room));
    }
    @Test void endReportShowsFinalScoreAndUsesTheKitToKeepDepletedSuppliesVisible()throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        var alex=person(0,"Alex",true,true);
        var bee=person(1,"Bee",true,false);
        var survivor=person(1,"Chris");
        room.round=4;room.matchMode=0;room.roundsToWin=3;room.wins.put(0,1);room.wins.put(1,3);
        var card=RoundBriefing.composeReport(room,List.of(alex,bee,survivor),Map.of(
                alex.id(),new RoundBriefing.Stats(0,0,0),bee.id(),new RoundBriefing.Stats(0,2,3),
                survivor.id(),new RoundBriefing.Stats(13.5,0,0)),"TNT 矿车","C03",text,
                key->messages.getString("round-intro."+key),key->messages.getString("round-report."+key));
        String content=plain(card);
        assertEquals(3,heads(card));
        assertTrue(content.contains("第 4 回合结束"),content);
        assertTrue(content.contains("1 : 3")&&content.contains("先赢 3 局"),content);
        assertTrue(content.contains("装备  TNT 矿车")&&content.contains("地图  C03"),content);
        assertTrue(content.contains("Alex · 血量 0.0❤ · 剩余图腾 0 · 剩余 TNT 矿车 0"),content);
        assertTrue(content.contains("Bee · 血量 0.0❤ · 剩余图腾 2 · 剩余 TNT 矿车 3"),content);
        assertTrue(content.endsWith("Chris · 血量 6.8❤"),content);
        assertFalse(content.contains("{"),content);
        String styled=LegacyComponentSerializer.legacySection().serialize(card);
        assertTrue(styled.contains("§cAlex")&&styled.contains("§9Bee"),styled);
    }
    @Test void renamingMidRoundRefreshesTheRosterAndDeathFeedWithoutChangingStatsOrOtherFighters()throws Exception{
        var player=person(1,"RealAccount",true,true);
        var foe=person(0,"RealAccount2");
        var ally=person(0,"Teammate");
        room.roundFighters=List.of(foe,player,ally);
        var stats=new RoundBriefing.Stats(13,3,9);
        room.roundStats.put(player.id(),stats);
        RoundBriefing.rename(room,player.id(),"Visible",null);
        RoundBriefing.rename(room,UUID.randomUUID(),"Ignored",null);
        var updated=room.roundFighters.get(1);
        assertEquals(player.id(),updated.id());
        assertEquals(player.team(),updated.team());
        assertTrue(updated.trackTotems()&&updated.trackTntMinecarts());
        assertSame(stats,room.roundStats.get(player.id()));
        assertSame(foe,room.roundFighters.getFirst());
        assertSame(ally,room.roundFighters.getLast());
        assertEquals("RealAccount2 → Visible",plain(RoundBriefing.deathLine(text,"","{killer} → {victim}",foe,updated)));
        assertTrue(plain(compose(room.roundFighters)).contains("Visible"));
        RoundBriefing.rename(room,player.id(),"RealAccount",null);
        assertEquals(player,room.roundFighters.get(1));
    }
    @Test void deathFeedUsesTheConfiguredPrefixAndResolvesBothTemplates()throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        var alex=person(0,"Alex");var bee=person(1,"Bee");
        var kill=RoundBriefing.deathLine(text,"&6[Arena] &r",messages.getString("death-feed.kill"),alex,bee);
        var death=RoundBriefing.deathLine(text,"&6[Arena] &r",messages.getString("death-feed.death"),null,alex);
        assertEquals("[Arena] Alex 击杀了 Bee",plain(kill));
        assertEquals("[Arena] Alex 死亡了",plain(death));
        String styled=LegacyComponentSerializer.legacySection().serialize(kill);
        assertTrue(styled.contains("§6[Arena]")&&styled.contains("§cAlex")&&styled.contains("§9Bee"),styled);
    }
    @Test void missingReportMessagesAreMergedWithoutOverwritingExistingTemplates()throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        var owner=new YamlConfiguration();
        owner.set("round-intro.score","&f比分 {scores}");
        owner.set("death-feed.kill","&f{killer} → {victim}");
        FilesConfig.merge(owner,messages);
        for(String key:List.of("round-report.header","round-report.player","round-report.totems",
                "round-report.tnt-minecarts","death-feed.death"))assertEquals(messages.getString(key),owner.getString(key));
        assertEquals("&f比分 {scores}",owner.getString("round-intro.score"));
        assertEquals("&f{killer} → {victim}",owner.getString("death-feed.kill"));
    }
    @Test void compactsTheOldShippedHeadersWithoutReplacingCustomText()throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        var owner=new YamlConfiguration();
        owner.set("round-intro.header","&7&m----------------&r &7第 &e{round} &7回合 &r&7&m----------------");
        owner.set("round-report.header","&7&m----------------&r &7第 &e{round} &7回合结束 &r&7&m----------------");
        FilesConfig.merge(owner,messages);
        assertEquals("&7第 &e{round} &7回合",owner.getString("round-intro.header"));
        assertEquals("&7第 &e{round} &7回合结束",owner.getString("round-report.header"));

        owner.set("round-report.header","&a本场结算 · {round}");
        FilesConfig.merge(owner,messages);
        assertEquals("&a本场结算 · {round}",owner.getString("round-report.header"));
    }
    @Test void countsActualStacksAcrossStorageAndEquipment(){
        ItemStack[] items=new ItemStack[41];
        items[0]=stack(Material.TOTEM_OF_UNDYING,2);
        items[10]=stack(Material.TNT_MINECART,7);
        items[35]=stack(Material.TNT_MINECART,6);
        items[36]=stack(Material.IRON_BOOTS,1);
        items[40]=stack(Material.TOTEM_OF_UNDYING,1);
        assertEquals(new RoundBriefing.Stats(9.25,3,13),RoundBriefing.inventoryStats(9.25,items));
    }
    @Test void ordinarySwordKitDoesNotShowUnrelatedSupplyCounters()throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        var fighter=person(0,"Alex");room.round=2;
        var card=RoundBriefing.composeReport(room,List.of(fighter),Map.of(fighter.id(),
                        new RoundBriefing.Stats(20,0,0)),"剑术","R01",text,
                key->messages.getString("round-intro."+key),key->messages.getString("round-report."+key));
        String content=plain(card);
        assertTrue(content.contains("Alex · 血量 10.0❤"),content);
        assertFalse(content.contains("剩余图腾")||content.contains("剩余 TNT 矿车"),content);
    }
    private static ItemStack stack(Material material,int quantity){
        return new ItemStack(){
            @Override public Material getType(){return material;}
            @Override public int getAmount(){return quantity;}
        };
    }
}

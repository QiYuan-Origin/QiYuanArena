package cn.qiyuan.arena;

import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PartyMenuTest {
    @Test void activePartyHeadsStartAtZeroAndKeepTheFooter()throws Exception{
        var config=ConfigTest.resource("menus/studio.yml");
        var active=Studio.pageStyle(config,"main",0,36);
        int[] order=Studio.order(active.field("order"),54);
        int[] legacy=order.clone();
        Studio.alignPartyMembers(order);
        assertArrayEquals(new int[]{9,10,11,12,13,14,15,16},java.util.Arrays.copyOf(order,8));
        assertArrayEquals(java.util.Arrays.copyOfRange(legacy,45,54),java.util.Arrays.copyOfRange(order,45,54));
        assertEquals(54,java.util.Arrays.stream(order).distinct().count());
        assertArrayEquals(legacy,Studio.order(active.field("order"),54));
        int[] aligned=order.clone();
        Studio.alignPartyMembers(order);
        assertArrayEquals(aligned,order);
    }

    @Test void emptyPartyHasAnIndependentThreeRowLayout()throws Exception{
        var config=ConfigTest.resource("menus/studio.yml");
        var active=Studio.pageStyle(config,"main",0,36);
        var empty=Studio.pageStyle(config,"party-empty",0,36);
        assertNotSame(active.base(),empty.base());
        assertEquals(36,empty.base().getInt("size"));
        assertEquals(3,empty.base().getInt("rows"));
        int[] order=Studio.order(empty.field("order"),54);
        assertEquals(13,order[13]);
        assertEquals(18,order[18]);
        var page=new Menus.Page(UUID.randomUUID(),"arena-party");
        page.studioId="party-empty";
        assertFalse(Studio.fallbackControl(page,20,20,27,empty.slot(20)));
        assertFalse(Studio.fallbackControl(page,16,16,27,empty.slot(16)));
        config.set("pages.party-empty.slots.20.deleted",true);
        var changed=Studio.pageStyle(config,"party-empty",0,36);
        assertTrue(changed.slot(20).getBoolean("deleted"));
        assertFalse(active.slot(20)!=null&&active.slot(20).getBoolean("deleted"));
    }
    @Test void resolvedInviteLeavesOtherTargetsPendingAndIdentifiesTheCounterpart(){
        var sender=UUID.randomUUID();
        var targetA=UUID.randomUUID();
        var targetB=UUID.randomUUID();
        var pending=new ArenaLobby.Requests();
        for(var target:List.of(targetA,targetB)){
            var req=new ArenaLobby.Invitation(sender,List.of(target),null,ArenaLobby.Request.PARTY,100L,UUID.randomUUID(),null);
            assertTrue(req.partyInvite());
            assertEquals(sender,req.counterpart(target));
            assertEquals(target,req.counterpart(sender));
            pending.add(req);
        }
        assertTrue(pending.remove(pending.get(targetA)));
        assertSame(pending.get(targetB),pending.get(sender));
        var duel=new ArenaLobby.Invitation(sender,List.of(targetA),null,ArenaLobby.Request.DUEL,100L,UUID.randomUUID(),null);
        assertFalse(duel.partyInvite());
        assertEquals(sender,duel.counterpart(targetA));
    }

    @Test void expiryMessagesUseNamesAndPreserveOwnerOverrides()throws Exception{
        var defaults=ConfigTest.resource("messages.yml");
        var config=new YamlConfiguration();
        config.set("flow-expired","&7邀请已过期。");
        FilesConfig.merge(config,defaults);
        for(var key:List.of("flow-expired","flow-expired-sent"))
            assertTrue(config.getString(key,"").contains("{player}"));
        config.set("flow-expired","来自 {player} 的申请超时");
        FilesConfig.merge(config,defaults);
        assertEquals("来自 {player} 的申请超时",config.getString("flow-expired"));
    }

    @Test void threeIndependentInvitesSurviveEachOtherAndCannotRecreateADisbandedParty(){
        UUID captain=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID(),d=UUID.randomUUID(),e=UUID.randomUUID();
        var parties=new Parties.Rosters();
        var requests=new ArenaLobby.Requests();
        parties.create(captain);
        for(UUID id:List.of(b,c,d,e))
            requests.add(new ArenaLobby.Invitation(captain,List.of(id),null,ArenaLobby.Request.PARTY,100L,UUID.randomUUID(),null));
        for(UUID accepted:List.of(b,c,d)){
            var invite=requests.get(accepted);
            assertTrue(requests.approve(invite,accepted));
            assertTrue(requests.remove(invite));
            assertTrue(parties.join(invite.from(),accepted));
            assertTrue(requests.invalidatedByParty(captain,false).isEmpty());
            assertTrue(requests.invalidatedByParty(accepted,true).isEmpty());
        }
        assertEquals(List.of(captain,b,c,d),parties.group(captain));
        var stale=requests.get(e);
        assertEquals(List.of(captain,b,c,d),parties.remove(captain));
        assertEquals(List.of(stale),requests.invalidatedByParty(captain,true));
        assertTrue(requests.remove(stale));
        assertFalse(requests.approve(stale,e));
        assertFalse(parties.join(captain,e));
        parties.create(captain);
        assertFalse(requests.active(stale));
        for(UUID id:List.of(b,c,d,e))assertFalse(parties.exists(id));
    }

    @Test void rolesAllowOnlyTheCaptainToAssignAdminsAndRetainASoloCaptain(){
        var roster=new Parties.Rosters();
        UUID captain=UUID.randomUUID(),admin=UUID.randomUUID(),member=UUID.randomUUID(),guest=UUID.randomUUID();
        roster.create(captain);
        assertTrue(roster.join(captain,admin));
        assertFalse(roster.join(admin,guest));
        assertTrue(roster.assign(captain,admin,Parties.Role.ADMIN));
        assertTrue(roster.join(admin,member));
        assertFalse(roster.assign(admin,member,Parties.Role.ADMIN));
        assertFalse(roster.role(member).canKick(Parties.Role.ADMIN));
        assertFalse(roster.role(admin).canKick(Parties.Role.LEADER));
        assertFalse(roster.role(admin).canKick(Parties.Role.ADMIN));
        assertTrue(roster.role(admin).canKick(Parties.Role.MEMBER));
        assertTrue(roster.role(captain).canKick(Parties.Role.ADMIN));
        assertTrue(roster.assign(captain,admin,Parties.Role.MEMBER));
        assertFalse(roster.join(admin,guest));
        assertEquals(List.of(member),roster.remove(member));
        assertEquals(List.of(admin),roster.remove(admin));
        assertTrue(roster.exists(captain));
        assertEquals(List.of(captain),roster.group(captain));
        assertEquals(Parties.Role.LEADER,roster.role(captain));
    }

    @Test void partyCommandsAndRoleTextAreBundledAndUpgradeOldConfigurations()throws Exception{
        var plugin=ConfigTest.resource("plugin.yml");
        for(String command:List.of("party","partychat")){
            assertTrue(Commands.ROOTS.contains(command));
            assertEquals("arena.use",plugin.getString("commands."+command+".permission"));
        }
        var messages=ConfigTest.resource("messages.yml");
        var existing=new YamlConfiguration();
        FilesConfig.merge(existing,messages);
        var help=existing.getStringList("help-party-commands");
        for(String command:List.of("/party create","/party list","/party invite","/party accept","/party promote","/party kick","/party leave","/partychat","/party chat"))
            assertTrue(help.stream().anyMatch(line->line.contains(command)),command);
        var menus=ConfigTest.resource("menus/main.yml");
        for(String label:List.of("roles.leader","roles.admin","roles.member","actions.promote","actions.demote","actions.kick","disband.name"))
            assertFalse(menus.getString("party-ui."+label,"").isBlank(),label);
        assertTrue(ConfigTest.resource("hotbar.yml").getString("party.leave.leader-name","").contains("解散队伍"));
    }
}

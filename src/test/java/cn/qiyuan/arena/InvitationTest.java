package cn.qiyuan.arena;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InvitationTest {
    private final UUID author=UUID.randomUUID(), first=UUID.randomUUID(), second=UUID.randomUUID();
    private final ArenaLobby.Requests pending=new ArenaLobby.Requests();
    private ArenaLobby.Invitation invitation(ArenaLobby.Request type,UUID... players){
        return new ArenaLobby.Invitation(author,List.of(players),null,type,30_000,UUID.randomUUID(),null);
    }

    @Test void clickableCommandsAreScopedToRequestAndParticipant(){
        for(var kind:ArenaLobby.Request.values()){
            var request=invitation(kind,first);
            String prefix=switch(kind){
                case DUEL -> "/duel ";
                case PARTY -> "/party ";
                case READY,ROOM -> "/requests ";
            };
            String token=request.id().toString();
            for(String action:List.of("accept","deny","cancel")){
                assertEquals(prefix+action+" "+token,request.command(action));
                assertEquals(action.equals("cancel"),request.accepts(author,action,token,"player"));
                assertEquals(!action.equals("cancel"),request.accepts(first,action,token,"sender"));
                assertFalse(request.accepts(second,action,token,"sender"));
                assertFalse(request.accepts(first,action,UUID.randomUUID().toString(),"sender"));
            }
            assertTrue(request.accepts(first,"accept","SENDER","sender"));
            assertTrue(request.accepts(first,"decline",null,"sender"));
            assertFalse(request.accepts(first,"unknown",null,"sender"));
            assertFalse(request.expired(29_999));
            assertTrue(request.expired(30_000));
        }
    }

    @Test void oldChallengeCannotAcceptOrExpireNewChallenge(){
        var old=invitation(ArenaLobby.Request.DUEL,first);
        var next=invitation(ArenaLobby.Request.DUEL,first);
        pending.add(old);
        assertTrue(pending.remove(old));
        pending.add(next);
        assertFalse(pending.remove(old));
        assertFalse(next.accepts(first,"accept",old.id().toString(),"sender"));
        assertSame(next,pending.get(first));
        assertTrue(pending.approve(next,first));
        assertFalse(pending.approve(next,first));
        assertTrue(pending.remove(next));
        assertFalse(pending.containsKey(author));
        assertFalse(pending.containsKey(first));
    }

    @Test void independentPartyInvitesCanBeWithdrawnIndividually(){
        var a=invitation(ArenaLobby.Request.PARTY,first);
        var b=invitation(ArenaLobby.Request.PARTY,second);
        pending.add(a);
        pending.add(b);
        assertEquals(List.of(a,b),pending.list(author));
        assertTrue(pending.remove(a));
        assertSame(b,pending.get(author));
        assertSame(b,pending.get(second));
        assertFalse(pending.containsKey(first));
        assertTrue(pending.remove(b));
        assertTrue(pending.list(author).isEmpty());
    }

    @Test void joiningRoomNeedsOneVotePerMemberAndClearsVotesOnDecline(){
        var room=invitation(ArenaLobby.Request.ROOM,first,second);
        pending.add(room);
        assertFalse(pending.approve(room,author));
        assertFalse(pending.approve(room,first));
        assertTrue(pending.approved(room,first));
        assertFalse(pending.approve(room,first));
        assertTrue(pending.remove(room));
        assertFalse(pending.approved(room,first));
        assertFalse(pending.approve(room,second));
        assertFalse(pending.containsKey(second));
        var again=invitation(ArenaLobby.Request.ROOM,first,second);
        pending.add(again);
        assertFalse(pending.approve(again,second));
        assertTrue(pending.approve(again,first));
        assertTrue(pending.remove(again));
    }

    @Test void expiredChatActionsAreNeverParsedAsKitNames(){
        String token=UUID.randomUUID().toString();
        for(String action:List.of("accept","deny","decline","cancel")){
            assertTrue(ArenaLobby.responseCommand(action,token,false,true));
            assertTrue(ArenaLobby.responseCommand(action,token,false,false));
            assertFalse(ArenaLobby.responseCommand(action,"sword",false,true));
            assertTrue(ArenaLobby.responseCommand(action,"sword",true,true));
            assertFalse(ArenaLobby.responseCommand(action,null,false,true));
        }
        assertFalse(ArenaLobby.responseCommand("Steve","sword",false,true));
    }

    @Test void messagesIncludeControlsAndAllFourRequestTypes()throws Exception{
        var messages=ConfigTest.resource("messages.yml");
        for(var key:List.of("duel","party","ready","room"))for(var suffix:List.of("-sent","-received")){
            String text=messages.getString(key+suffix,"");
            assertTrue(text.contains("{player}"),key);
            assertTrue(text.contains("{seconds}"),key);
            if(key.equals("duel"))assertTrue(text.contains("{bounce}")&&text.contains("{splash}"));
        }
        for(var key:List.of("request-invalid","request-ambiguous","request-usage","party-usage","request-busy",
                "request-team-changed","request-editing","request-empty","request-denied","room-voted",
                "duel-accept","duel-deny","duel-cancel","duel-splash-on","duel-splash-off","duel-bounce-on","duel-bounce-off"))
            assertFalse(messages.getString(key,"").isBlank(),key);
    }
    @Test void duelCommandOpensWithoutImplicitlyChoosingCrystal(){
        assertEquals("",ArenaLobby.duelCommandKit(new String[]{"Target"}));
        assertEquals("vanilla",ArenaLobby.duelCommandKit(new String[]{"Target","crystal"}));
        assertEquals("sword",ArenaLobby.duelCommandKit(new String[]{"Target","sword","3"}));
        assertEquals("",ArenaLobby.duelCommandKit(new String[]{"Target","settings"}));
    }

    @Test void changingDuelKitsKeepsTheTargetAndExplicitRulesWithoutSubmitting(){
        var initial=ArenaLobby.duelDraft(first,"",3,false,PvpRules.defaults());
        assertFalse(initial.direct());
        assertFalse(initial.free());
        assertTrue(initial.splash());
        assertTrue(initial.kit().isEmpty());
        var draft=initial;
        for(String key:List.of("vanilla","sword","flash",LegacyKits.UHC,"axe")){
            draft=draft.kit(key);
            assertEquals(first,draft.target());
            assertEquals(key,draft.kit());
            assertEquals(3,draft.wins());
            assertEquals(Boolean.FALSE,draft.bounce());
            assertEquals(key.equals("vanilla"),draft.free());
            assertFalse(draft.direct());
        }
        assertTrue(initial.kit().isEmpty());
    }
}

package cn.qiyuan.arena;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RulesTest {
    @Test void partyMustFitOneTeam(){assertEquals(-1,Rules.availableTeam(2,3,List.of(0,0,1,1),2));}
    @Test void incompletePartyIsNotSplit(){assertEquals(1,Rules.availableTeam(3,3,List.of(0,0,1),2));}
    @Test void fullRosterRejectsSolo(){assertEquals(-1,Rules.availableTeam(2,1,List.of(0,1),1));}
    @Test void supportsMoreThanTwoTeams(){assertEquals(3,Rules.availableTeam(4,1,List.of(0,1,2),1));}
    @Test void simultaneousTeamDeathsDraw(){assertTrue(Rules.soleTeam(List.of()).isEmpty());}
    @Test void oneTeamWinsEvenWithSeveralPlayers(){assertEquals(2,Rules.soleTeam(List.of(2,2,2)).orElseThrow());}
    @Test void multipleAliveTeamsDoNotSettle(){assertTrue(Rules.soleTeam(List.of(0,1,1)).isEmpty());}
    @Test void equalScoresDraw(){assertTrue(Rules.uniqueLeader(Map.of(0,20,1,20,2,7)).isEmpty());}
    @Test void higherScoreWins(){assertEquals(3,Rules.uniqueLeader(Map.of(0,8,1,20,2,10,3,21)).orElseThrow());}
    @Test void noScoreHasNoWinner(){assertTrue(Rules.uniqueLeader(Map.of()).isEmpty());}
    @ParameterizedTest @CsvSource({"1.21.10,false","1.21.11,true","1.21.12,true","1.22,true","26.1,true","26.2,true","1.20.6,false","invalid,false"})
    void minimumVersion(String version,boolean expected){assertEquals(expected,ArenaPlugin.supported(version));}
}

package cn.qiyuan.arena;

import java.util.*;

/** Pure match rules, also used by admission and same-tick elimination settlement. */
final class Rules {
    private Rules() { }
    static int availableTeam(int teams, int size, Collection<Integer> roster, int partySize) {
        for (int team = 0; team < teams; team++) {
            int count = 0;
            for (int assigned : roster) if (assigned == team) count++;
            if (count + partySize <= size) return team;
        }
        return -1;
    }
    static OptionalInt soleTeam(Collection<Integer> aliveTeams) {
        Set<Integer> distinct = new HashSet<>(aliveTeams);
        return distinct.size() == 1 ? OptionalInt.of(distinct.iterator().next()) : OptionalInt.empty();
    }
    static OptionalInt uniqueLeader(Map<Integer,Integer> scores) {
        int highest = Integer.MIN_VALUE, leader = -1, ties = 0;
        for (var entry : scores.entrySet()) {
            if (entry.getValue() > highest) { highest = entry.getValue(); leader = entry.getKey(); ties = 1; }
            else if (entry.getValue() == highest) ties++;
        }
        return ties == 1 ? OptionalInt.of(leader) : OptionalInt.empty();
    }
}

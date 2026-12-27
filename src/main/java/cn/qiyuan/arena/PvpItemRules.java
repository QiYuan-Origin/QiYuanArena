package cn.qiyuan.arena;

final class PvpItemRules {
    private PvpItemRules() {}

    static boolean mayChangeResurrection(org.bukkit.event.EventPriority priority) {
        return priority == org.bukkit.event.EventPriority.HIGHEST;
    }

    static boolean swapMatches(Room markedRoom, int markedGeneration, Room currentRoom, int currentGeneration,
                               long readyAtTick, long tick) {
        return markedRoom != null && markedRoom == currentRoom && markedGeneration == currentGeneration
                && readyAtTick >= tick && readyAtTick <= tick + 1;
    }
}

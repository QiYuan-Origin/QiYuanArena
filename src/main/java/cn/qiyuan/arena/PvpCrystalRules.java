package cn.qiyuan.arena;

import org.bukkit.Material;

final class PvpCrystalRules {
    private PvpCrystalRules() {}

    static final int STALE_TICKS=6;

    static boolean support(Material material){return material==Material.OBSIDIAN||material==Material.BEDROCK;}

    static boolean recent(long now,long age){return age<=now&&now-age<=STALE_TICKS;}

    static boolean matureReplacement(long now,long age){return age<now;}
}

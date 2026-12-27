package cn.qiyuan.arena;

import java.util.Collection;
import java.util.List;

/** Kit defaults and per-match health-display selection. */
final class HealthRules {
    private static final String CONFIG_PATH = "duels.health-display.disabled-kits";

    private HealthRules() { }

    static boolean enabled(ArenaPlugin plugin, Room room) {
        if (room == null) return false;
        if (room.healthDisplayEnabled != null) return room.healthDisplayEnabled;
        return resolve(plugin, room.matchKey, room.healthDisplayOverride);
    }

    static boolean enabled(ArenaPlugin plugin, String kit, Boolean override) {
        return resolve(plugin, kit, override);
    }

    static boolean locked(ArenaPlugin plugin, String kit) {
        return disabled(kit, plugin.getConfig().getStringList(CONFIG_PATH));
    }

    static boolean resolve(ArenaPlugin plugin, String kit, Boolean override) {
        return resolve(kit, plugin.getConfig().getStringList(CONFIG_PATH), override);
    }

    static boolean resolve(String kit, Collection<String> disabledKits, Boolean override) {
        // These Kits deliberately never reveal health, including in manually configured matches.
        if (disabled(kit, disabledKits)) return false;
        return override == null || override;
    }

    static boolean disabled(String kit, Collection<String> disabledKits) {
        String key = normalize(kit);
        if (key.isEmpty()) return false;
        return disabledKits.stream().map(HealthRules::normalize).anyMatch(key::equals);
    }

    static void validateDisabledKits(org.bukkit.configuration.ConfigurationSection config) {
        if (!config.isList(CONFIG_PATH))
            throw new IllegalArgumentException(CONFIG_PATH + " 必须为 Kit 列表。");
        List<String> kits = config.getStringList(CONFIG_PATH);
        for (String kit : kits) {
            if (kit == null || kit.isBlank())
                throw new IllegalArgumentException(CONFIG_PATH + " 不能包含空 Kit。");
            try {
                MatchFlow.key(kit);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException(CONFIG_PATH + " 包含无效 Kit：" + kit, invalid);
            }
        }
    }

    static String status(ArenaPlugin plugin, String kit, Boolean override) {
        String state = locked(plugin, kit) ? "locked"
                : enabled(plugin, kit, override) ? "enabled" : "disabled";
        return plugin.files.menus.getString("arena.health-display." + state,
                switch (state) {
                    case "enabled" -> "&a开启";
                    case "locked" -> "&c此 Kit 已禁用";
                    default -> "&7关闭";
                });
    }

    private static String normalize(String kit) {
        if (kit == null || kit.isBlank()) return "";
        return MatchFlow.key(kit.strip());
    }
}

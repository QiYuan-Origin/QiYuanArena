package cn.qiyuan.arena;

import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HealthRulesTest {
    private static final List<String> DISABLED = List.of("axe", "sword", "uhc");

    @Test void configuredKitsAreForcedOffEvenWithAnOverride() {
        assertFalse(HealthRules.resolve("axe", DISABLED, true));
        assertFalse(HealthRules.resolve("sword", DISABLED, null));
        assertFalse(HealthRules.resolve("uhc", DISABLED, false));
    }

    @Test void otherKitsDefaultOnAndCanBeOverriddenPerMatch() {
        assertTrue(HealthRules.resolve("spearmace", DISABLED, null));
        assertTrue(HealthRules.resolve("vanilla", DISABLED, true));
        assertFalse(HealthRules.resolve("axe", DISABLED, false));
    }

    @Test void disabledListUsesCanonicalKitNames() {
        assertTrue(HealthRules.disabled("crystal", List.of("vanilla")));
        assertTrue(HealthRules.disabled("AXE", List.of("axe")));
        assertFalse(HealthRules.disabled("flash", DISABLED));
    }

    @Test void roomReadsItsFrozenDisplayState() {
        var config = new YamlConfiguration();
        var room = new Room("health-test", UUID.randomUUID(), false, config);
        room.matchKey = "spearmace";
        room.healthDisplayOverride = false;
        room.healthDisplayEnabled = false;
        assertFalse(HealthRules.enabled(null, room));
        room.healthDisplayEnabled = true;
        assertTrue(HealthRules.enabled(null, room));
    }

    @Test void menuChoiceCopiesKeepThePerMatchOverride() {
        var choice = new ArenaLobby.Choice(1, "vanilla", "", null, false, true, null, false, 3)
                .healthDisplay(false);
        assertEquals(Boolean.FALSE, choice.kit("spearmace").healthDisplayOverride());
        assertEquals(Boolean.FALSE, choice.map("arena").wins(4).pvp(PvpRules.defaults()).healthDisplayOverride());
    }
}

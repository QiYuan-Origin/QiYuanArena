package cn.qiyuan.arena;

import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RogueAbilitiesTest {
    private final UUID self = UUID.randomUUID(), teammate = UUID.randomUUID();
    private final UUID first = UUID.randomUUID(), second = UUID.randomUUID();
    private final Room room = new Room("rogue-test", self, false, new YamlConfiguration());

    RogueAbilitiesTest() {
        room.matchMode = 1;
        room.state = Room.State.PLAYING;
        room.members.put(self, 0);
        room.members.put(teammate, 0);
        room.members.put(first, 1);
        room.members.put(second, 1);
        room.alive.addAll(room.members.keySet());
    }

    private RogueAbilities.Life equipped(String... abilities) throws Exception {
        var owned = Set.of(abilities);
        return new RogueAbilities.Life(room, ConfigTest.resource("rogue.yml"), id -> owned.contains(id) ? 1 : 0);
    }

    @Test void defaultRulesAreAllPresentAndHaveTheSameKeysAsTheCombatHooks() throws Exception {
        var config = ConfigTest.resource("rogue.yml");
        var abilities = config.getConfigurationSection("abilities");
        assertNotNull(abilities);
        assertEquals(Set.of("bloodlust", "combo", "parry", "last-stand", "toughness", "agility",
                "archer", "axe", "recovery", "barrier", "precision", "revenge"), abilities.getKeys(false));
        var life = new RogueAbilities.Life(room, config, id -> 1);
        assertEquals(60, life.ticks("combo.seconds", 0));
        assertEquals(40, life.ticks("parry.seconds", 0));
        assertEquals(1, life.value("parry.amplifier", 0));
        assertEquals(80, life.ticks("last-stand.seconds", 0));
        assertEquals(40, life.ticks("axe.seconds", 0));
        assertEquals(60, life.ticks("precision.seconds", 0));
        assertEquals(1, life.value("archer.arrows", 0));
        assertEquals(2, life.value("revenge.uses", 0));
    }

    @Test void spectatorsDeadPlayersPrepSettlementAndFriendlyFireNeverEarnProcs() {
        assertTrue(RogueAbilities.enemies(room, self, first));
        assertFalse(RogueAbilities.enemies(room, self, self));
        assertFalse(RogueAbilities.enemies(room, self, teammate));
        room.friendlyFire = true;
        assertFalse(RogueAbilities.enemies(room, self, teammate));
        room.spectators.add(first);
        assertFalse(RogueAbilities.enemies(room, self, first));
        room.spectators.clear();
        room.alive.remove(first);
        assertFalse(RogueAbilities.enemies(room, self, first));
        room.alive.add(first);
        room.exited.add(self);
        assertFalse(RogueAbilities.enemies(room, self, first));
        room.exited.clear();
        room.preparation = new RoundReady();
        assertFalse(RogueAbilities.enemies(room, self, first));
        room.preparation = null;
        room.state = Room.State.RESETTING;
        assertFalse(RogueAbilities.enemies(room, self, first));
    }

    @Test void repeatedEnemyAndTeammateDeathsUseDifferentHealsAndCounters() throws Exception {
        var life = equipped("bloodlust", "revenge");
        assertEquals(4, life.deathHeal(self, first, self));
        assertEquals(0, life.deathHeal(self, first, null));
        assertEquals(0, life.deathHeal(self, second, teammate));
        assertEquals(0, life.deathHeal(self, self, first));
        assertEquals(3, life.deathHeal(self, teammate, second));
        assertEquals(3, life.deathHeal(self, teammate, null));
        assertEquals(0, life.deathHeal(self, teammate, first));
        assertEquals(4, life.deathHeal(self, second, self));
        room.alive.remove(self);
        assertEquals(0, life.deathHeal(self, first, self));
        room.alive.add(self);
        assertEquals(3, equipped("revenge").deathHeal(self, teammate, first));
    }

    @Test void onlyActualBlocksGrantParryAndAbsorptionStillCountsAsAnEffectiveHit() {
        var shield = RogueAbilities.Impact.read(true, -5, 0, 0);
        assertTrue(shield.parry());
        assertFalse(shield.hit());
        var fromBehind = RogueAbilities.Impact.read(true, 0, 0, 4);
        assertFalse(fromBehind.parry());
        assertTrue(fromBehind.hit());
        var absorbed = RogueAbilities.Impact.read(false, 0, -4, 0);
        assertFalse(absorbed.parry());
        assertTrue(absorbed.hit());
        var rejected = RogueAbilities.Impact.read(false, -2, 0, 0);
        assertFalse(rejected.parry());
        assertFalse(rejected.hit());
        var invalid = RogueAbilities.Impact.read(true, Double.NEGATIVE_INFINITY, Double.NaN, Double.POSITIVE_INFINITY);
        assertFalse(invalid.parry());
        assertFalse(invalid.hit());
    }

    @Test void noAbilityBenefitsBeforeTheCardIsChosen() throws Exception {
        var life = equipped();
        assertEquals(0, life.deathHeal(self, first, self));
        assertEquals(0, life.deathHeal(self, teammate, first));
        assertFalse(life.proc("parry", 10, 8));
        assertFalse(life.proc("archer", 10, 3));
        assertFalse(life.proc("axe", 10, 6));
        assertFalse(life.lastStand(1, 20));
        assertEquals(0, life.barrier(1));
        assertEquals(0, life.bonus("toughness", "health", 2));
        assertEquals(0, life.bonus("agility", "speed", 0.05));
        life.contact(1);
        assertEquals(0, life.recovery(201));
        for (int i = 1; i <= 4; i++) {
            assertFalse(life.combo(first, i));
            assertFalse(life.precision(i, i));
        }
    }

    @Test void actualCardSelectionCarriesOnlyTheOwnersUpgradeAndFrozenRulesToTheNextLife() throws Exception {
        var config = ConfigTest.resource("rogue.yml");
        config.set("abilities.bloodlust.heal", 5.5);
        var draft = new RogueDraft(new RogueCards(config), RogueCards.Pool.FULL);
        room.rogue = draft;
        var owned = draft.growth(self);
        var rng = new Random(321);
        for (int i = 0; i < 128 && owned.level("bloodlust") == 0; i++) {
            var hand = draft.cards.draw(owned, RogueCards.Pool.FULL, draft.round(room, self), rng);
            assertFalse(hand.isEmpty());
            var chosen = hand.stream().filter(card -> card.id().equals("bloodlust")).findFirst().orElse(hand.getFirst());
            draft.cards.apply(owned, chosen);
            draft.cards.apply(owned, chosen);
        }
        assertEquals(1, owned.level("bloodlust"));
        config.set("abilities.bloodlust.heal", 10);
        var next = new RogueAbilities.Life(room, draft.cards.config(), draft.growth(self)::level);
        var other = new RogueAbilities.Life(room, draft.cards.config(), draft.growth(teammate)::level);
        assertEquals(5.5, next.deathHeal(self, first, self));
        assertEquals(0, other.deathHeal(teammate, first, teammate));
        draft.depart(self);
        assertEquals(0, draft.growth(self).level("bloodlust"));
    }

    @Test void targetSwapBreaksComboCooldownCannotBePrecharged() throws Exception {
        var life = equipped("combo");
        assertFalse(life.combo(first, 1));
        assertFalse(life.combo(first, 2));
        assertFalse(life.combo(second, 3));
        assertFalse(life.combo(second, 4));
        assertTrue(life.combo(second, 5));
        assertFalse(life.combo(second, 6));
        assertFalse(life.combo(second, 164));
        assertFalse(life.combo(second, 165));
        assertFalse(life.combo(second, 166));
        assertTrue(life.combo(second, 167));
    }

    @Test void aMissOrShieldBreaksPrecisionAndOneArrowCannotProcTwice() throws Exception {
        var life = equipped("precision");
        life.shoot(first);
        assertFalse(life.precision(life.takeShot(first), 1));
        assertNull(life.takeShot(first));
        life.shoot(UUID.randomUUID()); // Miss.
        life.shoot(second);
        assertFalse(life.precision(life.takeShot(second), 2));
        life.shoot(teammate);
        assertNotNull(life.takeShot(teammate)); // Shield contact consumes the shot without granting a hit.
        life.shoot(self);
        assertFalse(life.precision(life.takeShot(self), 4));
        assertTrue(life.precision(6, 5));
        assertFalse(life.precision(6, 6));
        assertFalse(life.precision(7, 124));
        assertFalse(life.precision(8, 125));
        assertTrue(life.precision(9, 126));
        assertNull(equipped("precision").takeShot(self));
    }

    @Test void independentCooldownsUseSecondsAndResetPerLife() throws Exception {
        var life = equipped("archer", "axe", "parry");
        assertTrue(life.proc("archer", 0, 9));
        assertTrue(life.proc("axe", 0, 9));
        assertTrue(life.proc("parry", 0, 9));
        assertFalse(life.proc("archer", 59, 9));
        assertTrue(life.proc("archer", 60, 9));
        assertFalse(life.proc("axe", 119, 9));
        assertTrue(life.proc("axe", 120, 9));
        assertFalse(life.proc("parry", 159, 9));
        assertTrue(life.proc("parry", 160, 9));
        assertTrue(equipped("parry").proc("parry", 161, 9));
    }

    @Test void defenseThresholdsAreStrictAndNeverResurrect() throws Exception {
        var life = equipped("last-stand", "barrier");
        assertFalse(life.lastStand(0, 26));
        assertEquals(0, life.barrier(0));
        assertFalse(life.lastStand(8, 26));
        assertFalse(life.lastStand(6, 20));
        assertTrue(life.lastStand(7, 26));
        assertFalse(life.lastStand(1, 26));
        assertEquals(0, life.barrier(4));
        assertEquals(4, life.barrier(3.99));
        assertEquals(0, life.barrier(1));
        var next = equipped("last-stand", "barrier");
        assertTrue(next.lastStand(3, 20));
        assertEquals(4, next.barrier(3));
    }

    @Test void contactResetsRecoveryDelayThenHealsEveryThreeSeconds() throws Exception {
        var life = equipped("recovery");
        assertEquals(0, life.recovery(1));
        life.contact(10);
        assertEquals(0, life.recovery(169));
        assertEquals(1, life.recovery(170));
        assertEquals(0, life.recovery(229));
        assertEquals(1, life.recovery(230));
        life.contact(255);
        assertEquals(0, life.recovery(290));
        assertEquals(0, life.recovery(414));
        assertEquals(1, life.recovery(415));
    }

    @Test void stackedBonusesAndAdminValuesAreAppliedWithoutExceedingTheConfiguredCap() throws Exception {
        var config = ConfigTest.resource("rogue.yml");
        var life = new RogueAbilities.Life(room, config, id -> 10);
        assertEquals(6, life.bonus("toughness", "health", 0));
        assertEquals(0.15, life.bonus("agility", "speed", 0), 1e-9);
        config.set("abilities.toughness.max-level", 2);
        config.set("abilities.toughness.health", 3.5);
        config.set("abilities.agility.speed", 0.03);
        config.set("abilities.revenge.uses", 1);
        config.set("abilities.revenge.heal", 5);
        config.set("abilities.recovery.delay", 0.5);
        config.set("abilities.recovery.interval", 1);
        config.set("abilities.recovery.heal", 2);
        assertEquals(7, life.bonus("toughness", "health", 0));
        assertEquals(0.09, life.bonus("agility", "speed", 0), 1e-9);
        assertEquals(5, life.revenge());
        assertEquals(0, life.revenge());
        life.contact(1);
        assertEquals(0, life.recovery(10));
        assertEquals(2, life.recovery(11));
        assertEquals(0, life.recovery(30));
        assertEquals(2, life.recovery(31));
    }
}

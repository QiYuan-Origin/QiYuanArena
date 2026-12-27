package cn.qiyuan.arena;

import org.junit.jupiter.api.Test;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class FlashLifecycleTest {
    private static final Path SOURCE = Path.of("src/main/java/cn/qiyuan/arena");

    @Test void suppliedKitCleanupIsRoomScopedAndRequiresPendingRecovery() throws IOException {
        String runtime = method(Files.readString(SOURCE.resolve("FlashRuntime.java")),
                "void cleanup(Player p,Room room)");
        assertTrue(runtime.contains("session.room==room"));
        assertTrue(runtime.contains("sessions.remove(playerId,session)"));
        assertTrue(runtime.contains("plugin.states.pending(playerId)"));
        assertTrue(runtime.contains("p.getWorld()==room.world"));
        assertTrue(runtime.indexOf("p.closeInventory()") < runtime.indexOf("p.setItemOnCursor(null)"));
        assertTrue(runtime.indexOf("p.setItemOnCursor(null)") < runtime.indexOf("p.getInventory().clear()"));
        assertTrue(runtime.contains("if(session.suppliedEnderChest)"));
    }

    @Test void personalFlashStateCleanupDoesNotClearPlayerOwnedItems() throws IOException {
        String runtime = method(Files.readString(SOURCE.resolve("FlashRuntime.java")),
                "void clearPersonalFlash(Player p)");
        assertFalse(runtime.contains("getInventory().clear()"));
        assertFalse(runtime.contains("setItemOnCursor(null)"));
        assertFalse(runtime.contains("getEnderChest().clear()"));
        assertFalse(runtime.contains("setTotalExperience(0)"));
    }

    @Test void personalFlashHitsOnlyAllowedParticipantsInTheSameMatch() {
        UUID attacker = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        Room match = new Room("duel", attacker, true, new YamlConfiguration());
        Room anotherMatch = new Room("another", target, true, new YamlConfiguration());
        match.state = Room.State.PLAYING;
        match.members.put(attacker, 0);
        match.members.put(target, 1);
        match.alive.add(attacker);
        match.alive.add(target);

        assertTrue(FlashRuntime.personalFlashCanDamage(match, attacker, match, target));
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, anotherMatch, target));
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, null, target));
        assertFalse(FlashRuntime.personalFlashCanDamage(null, attacker, match, target));
        assertTrue(FlashRuntime.personalFlashCanDamage(null, attacker, null, target));
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, match, attacker));

        match.members.put(target, 0);
        match.friendlyFire = false;
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, match, target));
        match.friendlyFire = true;
        assertTrue(FlashRuntime.personalFlashCanDamage(match, attacker, match, target));
        match.spectators.add(target);
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, match, target));
        match.spectators.clear();
        match.exited.add(target);
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, match, target));
        match.exited.clear();
        match.alive.remove(target);
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, match, target));
        match.alive.add(target);
        match.state = Room.State.RESETTING;
        assertFalse(FlashRuntime.personalFlashCanDamage(match, attacker, match, target));
    }

    @Test void delayedFlashItemReturnsRequireTheirOriginalRoundSession() throws IOException {
        String manager = Files.readString(SOURCE.resolve("FlashModeManager.java"));
        String brush = method(manager, "private void returnMagicBrushLater(");
        assertTrue(brush.contains("FlashRuntime.Session session = plugin.flashRuntime.session(playerId)"));
        assertTrue(brush.indexOf("isCurrentSession(session, player)") < brush.indexOf("getInventory().addItem"));

        String trident = method(manager, "private void schedulePayloadTridentReturn(");
        assertTrue(trident.contains("FlashRuntime.CombatScope scope = plugin.flashRuntime.captureCombatScope(player)"));
        assertTrue(trident.indexOf("isCurrentFlashEffect(scope, room)") < trident.indexOf("giveOrDrop(player"));
        assertTrue(trident.contains("trident.remove()"));
    }

    @Test void delayedFlyingSwordReturnsCannotCrossRoundBoundary() throws IOException {
        String manager = Files.readString(SOURCE.resolve("FlashModeManager.java"));
        String flight = method(manager, "boolean crossbowSwordPayload, double externalDamageMultiplier)");
        assertTrue(flight.contains("plugin.flashRuntime.captureCombatScope(owner)"));
        assertTrue(flight.contains("dropFlyingSwordForPickup(scope, room"));

        String monitor = method(manager, "private void monitorDroppedFlyingSword(");
        assertTrue(monitor.indexOf("isCurrentFlyingSword(scope, room)") < monitor.indexOf("returnFlyingSwordToOwner"));
        assertTrue(monitor.contains("FlashRules.swordReturnDelay(loyalty) + 19"));
        assertTrue(monitor.contains("item.remove()"));

        String returnPath = method(manager, "private void returnFlyingSwordToOwner(");
        assertTrue(returnPath.contains("Player owner = scope.actor()"));
        assertTrue(returnPath.indexOf("if (!isCurrentFlashEffect(scope, room)") < returnPath.indexOf("giveOrDrop(owner"));
        assertTrue(returnPath.contains("display.remove()"));

        String runtime = Files.readString(SOURCE.resolve("FlashRuntime.java"));
        String present = method(runtime, "boolean isPresentCombatActor(");
        assertTrue(present.contains("player.isOnline()"));
        String current = method(runtime, "boolean isCurrentCombatScope(");
        assertTrue(current.contains("room.generation!=scope.generation()"));
        assertTrue(current.contains("!room.alive.contains(id)"));
        assertTrue(current.contains("room.spectators.contains(id)"));
        assertTrue(current.contains("isCurrentSession(scope.session(),actor)"));
    }

    @Test void deathDoesNotDropFlashKitItemsOrAllowEliminatedPickup() throws IOException {
        String events = Files.readString(SOURCE.resolve("Events.java"));
        String death = method(events, "public void death(PlayerDeathEvent e)");
        assertTrue(death.contains("e.getDrops().clear()"));
        assertTrue(death.contains("e.setDroppedExp(0)"));
        String pickup = method(events, "public void pickup(EntityPickupItemEvent e)");
        assertTrue(pickup.contains("r.state!=Room.State.PLAYING"));
        assertTrue(pickup.contains("!r.alive.contains(p.getUniqueId())"));
        assertTrue(pickup.contains("e.setCancelled(true)"));
    }

    @Test void recoveryRetainsPlayerContentsHeldSlotAndSuppliedEnderChest() throws IOException {
        String states = Files.readString(SOURCE.resolve("PlayerStates.java"));
        String capture = method(states, "void capture(Player p)");
        String restore = method(states, "void restore(Player p)");
        assertTrue(capture.contains("p.getInventory().getContents()"));
        assertTrue(capture.contains("y.set(\"held\", p.getInventory().getHeldItemSlot())"));
        assertTrue(restore.contains("p.getInventory().setContents(contents)"));
        assertTrue(restore.contains("p.getInventory().setHeldItemSlot(y.getInt(\"held\"))"));
        assertTrue(restore.contains("if (y.isList(\"ender-chest\"))"));
    }

    @Test void roundHealthUsesEffectiveMaximumAtPreparationReadyBeforeCombat() throws IOException {
        assertEquals(24.0D, FlashRoundHealth.target(20.0D, 24.0D));
        assertEquals(20.0D, FlashRoundHealth.target(20.0D, Double.NaN));
        assertEquals(20.0D, FlashRoundHealth.target(20.0D, 0.0D));

        String preparation = method(Files.readString(SOURCE.resolve("Games.java")),
                "void tickPreparation()");
        int ready = preparation.indexOf("if(ready.advance(r.alive))");
        int refill = preparation.indexOf("refillAtPreparationReady(r,player)");
        int start = preparation.indexOf("r.startClock(System.nanoTime())");
        assertTrue(ready >= 0 && refill > ready && start > refill);
        assertFalse(preparation.substring(refill, start).contains("runTask"));
    }

    private static String method(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "Missing source method " + signature);
        int open = source.indexOf('{', start);
        assertTrue(open >= 0);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            else if (source.charAt(i) == '}' && --depth == 0) return source.substring(open, i + 1);
        }
        fail("Unclosed source method " + signature);
        return "";
    }
}

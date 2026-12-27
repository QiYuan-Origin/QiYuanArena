package cn.qiyuan.arena;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class NicknamesTest {
    private static String plain(Component line) {
        return PlainTextComponentSerializer.plainText().serialize(line);
    }

    @Test void uncachedPlayerIsBoundAtLoginExactlyOnceAndAccountRenamesFollowUuid(@TempDir Path dir) throws Exception {
        UUID id = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var file = dir.resolve("nicknames.yml").toFile();
        var reserved = NickBook.EMPTY.edit(null, "Alice", "Willow");
        FilesConfig.atomic(file, reserved.save());
        var yaml = new YamlConfiguration();
        yaml.load(file);
        var fresh = NickBook.load(yaml);
        assertEquals(reserved, fresh);
        assertTrue(fresh.visible(Map.of()).isEmpty());
        assertSame(fresh, fresh.bind(other, "Alice2"));
        var joined = fresh.bind(id, "ALICE");
        assertEquals("Willow", joined.visible(Map.of()).get(id).alias());
        assertSame(joined, joined.bind(id, "ALICE"));
        assertSame(joined, joined.bind(other, "Alice"));
        var renamed = joined.bind(id, "Renamed");
        assertEquals("Renamed", renamed.lookup(id, "Renamed").account());
        assertNull(renamed.lookup(other, "Alice"));
        assertNull(renamed.lookup(other, "Renamed"));
        FilesConfig.atomic(file, renamed.save());
        yaml.load(file);
        var restored = NickBook.load(yaml);
        assertEquals("Willow", restored.lookup(id, "Renamed").alias());
        var reset = restored.edit(null, "renamed", null);
        assertEquals(NickBook.EMPTY, reset);
        FilesConfig.atomic(file, reset.save());
        yaml.load(file);
        assertEquals(NickBook.EMPTY, NickBook.load(yaml));
    }

    @Test void changesAndResetsAreConfinedToTheSelectedAccountEvenBeforeFirstLogin() {
        var first = NickBook.EMPTY.edit(null, "One", "North").edit(null, "Two", "South");
        var second = first.edit(null, "ONE", "West");
        assertFalse(second.reserved("north", null));
        assertTrue(second.reserved("WEST", null));
        assertFalse(second.reserved("West", second.lookup(null, "one")));
        assertThrows(IllegalArgumentException.class, () -> second.edit(null, "One", "SOUTH"));
        var result = second.edit(null, "Two", null);
        assertEquals(1, result.entries().size());
        assertEquals("West", result.lookup(null, "one").alias());
        assertNull(result.lookup(null, "Two"));
    }

    @Test void aRealLoginTakesPrecedenceUntilItLeavesWithoutErasingTheReservation() {
        UUID one = UUID.randomUUID(), two = UUID.randomUUID();
        var book = NickBook.EMPTY.edit(one, "Alpha", "Beta");
        assertTrue(book.visible(Map.of("beta", two, "alpha", one)).isEmpty());
        assertEquals("Beta", book.visible(Map.of("alpha", one)).get(one).alias());
        assertEquals("Beta", book.lookup(one, "Alpha").alias());
    }

    @Test void playerNamesCannotInjectColorsSelectorsOrPaths() {
        for (String valid : List.of("玩家测试", "Sky_71", "0123456789abcdef")) assertTrue(NickBook.valid(valid));
        for (String invalid : List.of("", " ", "&cName", "§cName", "../name", "a\nb", "@a", "0123456789abcdef0"))
            assertFalse(NickBook.valid(invalid));
        assertFalse(NickBook.valid(null));
        var malformed = new YamlConfiguration();
        malformed.set("format", 1);
        malformed.set("players", List.of("bad row"));
        assertThrows(IllegalArgumentException.class, () -> NickBook.load(malformed));
    }

    @Test void joinQuitDeathAndDecoratedNamesDoNotReplaceOtherPlayersOrSuppressedMessages() {
        var line = Component.text("＋ ", NamedTextColor.GREEN).append(Component.text("Alex", NamedTextColor.GOLD))
                .append(Component.text(" 和 Alex_2、OtherAlex，Alex 退出了游戏"));
        var changed = Nicknames.substitute(line, "Alex", "Sky");
        assertEquals("＋ Sky 和 Alex_2、OtherAlex，Sky 退出了游戏", plain(changed));
        assertNull(Nicknames.substitute(null, "Alex", "Sky"));
        assertSame(changed, Nicknames.substitute(changed, "Sky", "Sky"));
        var translatable = Component.translatable("multiplayer.player.left", Component.text("Alex"));
        assertEquals(Component.translatable("multiplayer.player.left", Component.text("Sky")),
                Nicknames.substitute(translatable, "Alex", "Sky"));
    }

    @Test void nativeHoverAndShiftClickShowTheNicknameWithoutRedirectingPrivateMessages() {
        var id = UUID.randomUUID();
        var name = Component.text("Alex").insertion("Alex")
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.suggestCommand("/tell Alex "))
                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showEntity(
                        net.kyori.adventure.key.Key.key("minecraft:player"), id, Component.text("Alex")));
        var original = Component.translatable("multiplayer.player.joined", name);
        var updated = (net.kyori.adventure.text.TranslatableComponent) Nicknames.substitute(original, "Alex", "Sky");
        var changed = updated.arguments().getFirst().asComponent();
        assertEquals("Sky", plain(changed));
        assertEquals("Sky", changed.insertion());
        assertNull(changed.clickEvent());
        var hover = (net.kyori.adventure.text.event.HoverEvent.ShowEntity) changed.hoverEvent().value();
        assertEquals(id, hover.id());
        assertEquals("Sky", plain(hover.name()));
    }

    @Test void aRenameDuringTheRoundUsesTheNewNameWithoutEditingMessageBodies() {
        UUID id = UUID.randomUUID();
        Text text = new Text(null);
        text.reloadChat("&f{player} &7: &f{message}", true);
        text.chatTeam(id, "Alex", 1);
        var chat = text.chat(id, "Sky");
        assertNotNull(chat);
        var line = chat.render(null, Component.empty(), Component.text("Alex {player}"), null);
        assertEquals("Sky : Alex {player}", plain(line));
        assertTrue(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection()
                .serialize(line).contains("§9Sky"));
    }

    @Test void commandPermissionHelpAndOwnerMessageMigrationAreRegistered() throws Exception {
        var descriptor = ConfigTest.resource("plugin.yml");
        assertTrue(Commands.ROOTS.contains("nick"));
        assertEquals("arena.nick", descriptor.getString("commands.nick.permission"));
        assertEquals("op", descriptor.getString("permissions.arena.nick.default"));
        assertTrue(descriptor.getBoolean("permissions.arena.admin.children.arena.nick"));
        assertArrayEquals(new String[]{"nick", "Alex", "Sky"}, Commands.route("nick", new String[]{"Alex", "Sky"}));
        assertArrayEquals(new String[]{"Nick", "kit"}, Commands.route("duel", new String[]{"Nick", "kit"}));
        var old = new YamlConfiguration();
        old.set("config_version", 22);
        old.set("player-join", "欢迎 {player}");
        old.set("nick-set", "改名为 {nick}");
        FilesConfig.merge(old, ConfigTest.resource("messages.yml"));
        assertEquals("欢迎 {player}", old.getString("player-join"));
        assertEquals("改名为 {nick}", old.getString("nick-set"));
        for (String key : List.of("help-nick", "nick-usage", "nick-invalid", "nick-taken",
                "nick-none", "nick-set", "nick-reset", "nick-offline", "nick-failed")) {
            String template = old.getString(key);
            assertNotNull(template, key);
            String line = plain(new Text(null).render(template, Map.of("player", "Alex", "nick", "Sky")));
            assertFalse(line.contains("{") || line.contains("&"), line);
        }
    }
}

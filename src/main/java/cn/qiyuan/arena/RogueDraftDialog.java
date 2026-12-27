package cn.qiyuan.arena;

import com.google.gson.JsonParser;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.object.ObjectContents;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** One native dialog per hand. No inventory or client-supplied slot data is involved. */
final class RogueDraftDialog {
    private static final Key FONT = Key.key("arena:rogue");
    private static final Map<String, Component> ICONS = readIcons();
    private static final int WIDTH = 242;

    private RogueDraftDialog() {}

    /** The caller owns the hand, deadline and generation check. The returned hook invalidates all callbacks. */
    static Runnable show(ArenaPlugin plugin, Player player, List<RogueCards.Card> hand, int round, int seconds,
                         IntConsumer choose, Runnable exit) {
        if (hand.isEmpty()) throw new IllegalArgumentException("没有可供选择的卡牌");
        var config = plugin.files.menus;
        var values = Map.of("round", round, "seconds", seconds);
        Component title = plugin.text.render(config.getString("rogue-draw.dialog-title", "&6第 {round} 回合 &8· &f选择升级"), values);
        Component hint = plugin.text.render(config.getString("rogue-draw.dialog-hint",
                "&7请在 &e{seconds} 秒 &7内选择一项，超时随机选择"), values);
        Component refresh = plugin.text.render(config.getString("rogue-draw.dialog-exit", "&7重新查看本轮卡牌"), values);
        var base = DialogBase.builder(title).pause(false).canCloseWithEscape(true)
                .afterAction(DialogBase.DialogAfterAction.CLOSE).body(List.of(DialogBody.plainMessage(hint, 280))).build();

        var pending = new Pending(player, hand.size(), choose, exit);
        var options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofSeconds(seconds + 10L)).build();
        var buttons = new ArrayList<ActionButton>();
        for (int i = 0; i < hand.size(); i++) {
            var card = hand.get(i);
            var name = plugin.text.parse(card.name());
            buttons.add(ActionButton.create(button(card, name, plugin.hud.width(name)), tooltip(plugin.text, card),
                    WIDTH, action(plugin, pending, i, options)));
        }
        // Escape needs an explicit exit action on multi_action dialogs. It never selects or re-rolls a card.
        var reopen = ActionButton.create(refresh, null, 150, action(plugin, pending, -1, options));
        var type = DialogType.multiAction(buttons, reopen, 1);
        player.showDialog(Dialog.create(builder -> builder.empty().base(base).type(type)));
        return pending::cancel;
    }

    private static DialogAction action(ArenaPlugin plugin, Pending pending, int index, ClickCallback.Options options) {
        return DialogAction.customClick((response, audience) -> {
            if (!plugin.isEnabled()) return;
            if (Bukkit.isPrimaryThread()) pending.claim(audience, index);
            else Bukkit.getScheduler().runTask(plugin, () -> pending.claim(audience, index));
        }, options);
    }

    // Paper maintains a separate callback for each button. Release the shared owner and match references
    // on the first successful claim, including Esc, or when the lifecycle cancels the dialog.
    static final class Pending {
        private record Hand(Object owner, int size, IntConsumer choose, Runnable exit) {}
        private final AtomicReference<Hand> current;

        Pending(Object owner, int size, IntConsumer choose, Runnable exit) {
            current = new AtomicReference<>(new Hand(owner, size, choose, exit));
        }

        void claim(Object audience, int index) {
            Hand hand = current.get();
            if (hand == null || audience != hand.owner || index < -1 || index >= hand.size
                    || !current.compareAndSet(hand, null)) return;
            if (index == -1) hand.exit.run();
            else hand.choose.accept(index);
        }

        void cancel() { current.set(null); }
    }

    static Component tooltip(Text text, RogueCards.Card card) {
        var lines = new ArrayList<Component>();
        lines.add(text.parse(card.name()));
        for (String line : card.lore()) lines.add(text.parse(line));
        return Component.join(JoinConfiguration.newlines(), lines);
    }

    static Component button(RogueCards.Card card, Component name, int nameWidth) {
        // The same pack ships the marker and font. Let the client select its actual assets, including
        // manually installed packs and older external URLs that report SUCCESSFULLY_LOADED but lack this font.
        return Component.translatable("arena.rogue.draft.button.v1", "%2$s",
                label(card, name, true, nameWidth), label(card, name, false, nameWidth));
    }

    static Component label(RogueCards.Card card, Component name, boolean loaded, int nameWidth) {
        Component content = Component.empty().append(icon(card, loaded)).appendSpace().append(name);
        if (!loaded) return content;
        // 128x9 Arena panel at height 16: 228 px + the bitmap provider's one-pixel advance.
        // Keep the native hover border visible. Long custom labels retain vanilla scrolling.
        int free = 228 - 20 - nameWidth;
        if (free < 8) return content;
        return Component.empty().append(glyph("\ue4f0\ue4f1" + "\ue4f4".repeat(free / 2)))
                .append(content).append(glyph("\ue4f4".repeat(free - free / 2)));
    }

    static Component icon(RogueCards.Card card, boolean loaded) {
        String item = card.icon().name().toLowerCase(Locale.ROOT);
        if (loaded && ICONS.containsKey(item)) {
            Component base = ICONS.get(item);
            if (item.equals("potion") || item.equals("splash_potion")) {
                int color = switch (card.id()) {
                    case "healing" -> 0xf82423;
                    case "swiftness" -> 0x33ebff;
                    case "fireproof" -> 0xff9900;
                    case "regeneration" -> 0xcd5cab;
                    case "poison" -> 0x87a363;
                    case "weakness" -> 0x484d48;
                    case "slowness" -> 0x8bafe0;
                    default -> 0x385dc6;
                };
                return ICONS.get("potion_overlay").color(TextColor.color(color)).append(glyph("\ue4f2")).append(base);
            }
            if (item.startsWith("leather_")) {
                var leather = base.color(TextColor.color(0xa06540));
                var overlay = ICONS.get(item + "_overlay");
                return overlay == null ? leather : leather.append(glyph("\ue4f3")).append(overlay);
            }
            return base;
        }
        // The 1.21.11 client already has these atlases, including when Arena's optional pack was declined.
        var sprite = switch (item) {
            case "shield" -> ObjectContents.sprite(Key.key("minecraft:gui"), Key.key("minecraft:container/slot/shield"));
            case "target" -> ObjectContents.sprite(Key.key("minecraft:blocks"), Key.key("minecraft:block/target_side"));
            default -> QueueSprites.sprite(Key.key("minecraft", item));
        };
        return Component.object(sprite).color(NamedTextColor.WHITE).shadowColor(ShadowColor.none());
    }

    private static Component glyph(String value) {
        return Component.text(value, NamedTextColor.WHITE).font(FONT).shadowColor(ShadowColor.none());
    }

    private static Map<String, Component> readIcons() {
        var icons = new HashMap<String, Component>();
        try (var stream = Objects.requireNonNull(RogueDraftDialog.class.getResourceAsStream("/hud-pack/assets/arena/font/rogue.json"));
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            for (var provider : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("providers")) {
                var entry = provider.getAsJsonObject();
                if (!entry.has("file")) continue;
                String path = entry.get("file").getAsString();
                if (!path.startsWith("minecraft:")) continue;
                String name = path.substring(path.lastIndexOf('/') + 1, path.length() - 4);
                icons.put(name.equals("target_side") ? "target" : name, glyph(entry.getAsJsonArray("chars").get(0).getAsString()));
            }
        } catch (IOException e) {
            throw new IllegalStateException("抽卡肉鸽图标读取失败", e);
        }
        return Map.copyOf(icons);
    }
}

package cn.qiyuan.arena;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.keys.tags.EnchantmentTagKeys;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Bukkit;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

/** Edits a server-owned copy of one Kit slot through the vanilla dialog. */
final class FreeKitDialog {
    record LevelOptions(int first, int max, int existing) {
        boolean toggle() {
            return first == 1 && max == 1 && existing <= 1;
        }

        List<Integer> values() {
            List<Integer> levels = new ArrayList<>();
            levels.add(0);
            for (int level = first; level <= max; level++) levels.add(level);
            if (existing > 0 && (existing < first || existing > max)) levels.add(existing);
            return levels;
        }
    }

    private final ArenaPlugin plugin;
    private final Player player;
    private final ItemStack original;
    private final String slotName;
    private final BooleanSupplier active;
    private final Consumer<ItemStack> apply;
    private final Runnable back;
    private final boolean enchantmentsOnly;
    private final Map<Enchantment, Integer> originalLevels;
    private final int maxEnchantmentLevel;
    private final List<Enchantment> choices;
    private BukkitTask expiry;

    private FreeKitDialog(ArenaPlugin plugin, Player player, ItemStack item, String slotName,
                          BooleanSupplier active, Consumer<ItemStack> apply, Runnable back,
                          boolean enchantmentsOnly) {
        this.plugin = plugin;
        this.player = player;
        this.original = item.clone();
        this.slotName = slotName;
        this.active = active;
        this.apply = apply;
        this.back = back;
        this.enchantmentsOnly = enchantmentsOnly;
        originalLevels = original.getEnchantments();
        maxEnchantmentLevel = enchantmentsOnly
                ? plugin.getConfig().getInt("limits.max-enchantment-level", 5) : Integer.MAX_VALUE;
        var registry = enchantments();
        if (enchantmentsOnly) {
            choices = registry.stream()
                    .filter(e -> originalLevels.containsKey(e)
                            || maxEnchantmentLevel >= e.getStartLevel() && e.canEnchantItem(original))
                    .sorted(Comparator.comparing(Enchantment::key)).toList();
        } else {
            var curses = registry.getTagValues(EnchantmentTagKeys.CURSE);
            choices = registry.stream().filter(e -> allowed(e, original, curses))
                    .sorted(Comparator.comparing(e -> e.key().value())).toList();
        }
    }

    static void show(ArenaPlugin plugin, Player p, ItemStack item, String slotName,
                     BooleanSupplier active, Consumer<ItemStack> apply, Runnable back) {
        if (!active.getAsBoolean()) return;
        if (!valid(item)) {
            plugin.text.error(p, plugin.freeKit.label("dialog.invalid"));
            back.run();
            return;
        }
        new FreeKitDialog(plugin, p, item, slotName, active, apply, back, false)
                .open(item.getAmount(), item.getEnchantments(), null);
    }

    static boolean hasEnchantmentsToEdit(ArenaPlugin plugin, ItemStack item) {
        int cap = plugin.getConfig().getInt("limits.max-enchantment-level", 5);
        return !item.getEnchantments().isEmpty()
                || enchantments().stream().anyMatch(e -> cap >= e.getStartLevel() && e.canEnchantItem(item));
    }

    static void showEnchantments(ArenaPlugin plugin, Player player, ItemStack item, String slotName,
                                 BooleanSupplier active, Consumer<ItemStack> apply, Runnable back) {
        if (!active.getAsBoolean()) return;
        new FreeKitDialog(plugin, player, item, slotName, active, apply, back, true)
                .open(item.getAmount(), item.getEnchantments(), null);
    }

    private static org.bukkit.Registry<Enchantment> enchantments() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
    }

    private static int limit(ItemStack item) {
        return Math.min(item.getMaxStackSize(), item.getType().getMaxStackSize());
    }

    private static boolean allowed(Enchantment enchant, ItemStack item, Collection<Enchantment> curses) {
        return "minecraft".equals(enchant.key().namespace()) && !curses.contains(enchant)
                && enchant.canEnchantItem(item);
    }

    static boolean valid(ItemStack item) {
        if (item == null || item.isEmpty() || item.getAmount() < 1 || item.getAmount() > limit(item)) return false;
        var levels = item.getEnchantments();
        if (levels.isEmpty()) return true;
        var registry = enchantments();
        var curses = registry.getTagValues(EnchantmentTagKeys.CURSE);
        for (var entry : levels.entrySet()) {
            Enchantment e = entry.getKey();
            if (!e.equals(registry.get(e.key())) || !allowed(e, item, curses)
                    || entry.getValue() < e.getStartLevel() || entry.getValue() > e.getMaxLevel()) return false;
        }
        return conflict(levels) == null;
    }

    private static Component conflict(Map<Enchantment, Integer> levels) {
        for (Enchantment first : levels.keySet()) {
            for (Enchantment second : levels.keySet()) {
                if (!first.equals(second) && first.conflictsWith(second)) {
                    return first.description().append(Component.text(" × ")).append(second.description());
                }
            }
        }
        return null;
    }

    private Component text(String key) {
        return plugin.text.parse(label(key));
    }

    private String label(String key) {
        if (enchantmentsOnly) {
            var configured = plugin.files.menus.getString("enchantment-dialog." + key);
            if (configured != null) return configured;
        }
        return plugin.freeKit.label("dialog." + key);
    }

    private LevelOptions options(Enchantment enchantment) {
        int max = enchantment.canEnchantItem(original)
                ? Math.min(enchantment.getMaxLevel(), maxEnchantmentLevel) : 0;
        return new LevelOptions(enchantment.getStartLevel(), max, originalLevels.getOrDefault(enchantment, 0));
    }

    private void open(int amount, Map<Enchantment, Integer> levels, Component conflict) {
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.item(original).width(32).height(32).showDecorations(true).showTooltip(true)
                .description(DialogBody.plainMessage(original.effectiveName(), 165)).build());
        body.add(DialogBody.plainMessage(plugin.text.render(label("summary"),
                Map.of("slot", slotName, "max", limit(original))), 280));
        if (conflict != null) {
            body.add(DialogBody.plainMessage(text("conflict"), 280));
            body.add(DialogBody.plainMessage(conflict, 280));
        }
        List<DialogInput> fields = new ArrayList<>();
        if (!enchantmentsOnly && limit(original) > 1) {
            fields.add(DialogInput.numberRange("amount", text("amount"), 1, limit(original))
                    .initial((float) amount).step(1.0f).build());
        }
        for (int i = 0; i < choices.size(); i++) {
            Enchantment enchant = choices.get(i);
            int level = levels.getOrDefault(enchant, 0);
            LevelOptions selection = options(enchant);
            if (selection.toggle()) {
                fields.add(DialogInput.bool("e" + i, enchant.description()).initial(level == 1).build());
            } else {
                List<OptionEntry> options = new ArrayList<>();
                for (int n : selection.values()) {
                    Component name = n == 0 ? text("none") : n <= 10
                            ? Component.translatable("enchantment.level." + n) : Component.text(n);
                    options.add(OptionEntry.create(Integer.toString(n), name, level == n));
                }
                fields.add(DialogInput.singleOption("e" + i, 200, options, enchant.description(), true));
            }
        }
        // Both buttons and Esc share one claim. A retained Paper callback cannot edit a newer draft.
        var pending = new AtomicReference<>(this);
        ActionButton cancel = ActionButton.create(text("back"), null, 110, action(pending, false));
        if (fields.isEmpty()) body.add(DialogBody.plainMessage(text("fixed"), 260));
        var type = fields.isEmpty() ? DialogType.notice(cancel)
                : DialogType.confirmation(ActionButton.create(text("apply"), null, 110, action(pending, true)), cancel);
        DialogBase base = DialogBase.builder(text("title")).pause(false).canCloseWithEscape(true)
                .afterAction(DialogBase.DialogAfterAction.CLOSE).body(body).inputs(fields).build();
        player.showDialog(Dialog.create(builder -> builder.empty().base(base).type(type)));
        expiry = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pending.getAndSet(null) != null && active.getAsBoolean()) {
                player.closeDialog();
                back.run();
            }
        }, 5 * 60 * 20L);
    }

    private static DialogAction action(AtomicReference<FreeKitDialog> pending, boolean confirm) {
        return DialogAction.customClick((response, audience) -> {
            var current = pending.get();
            if (current == null || audience != current.player || !current.plugin.isEnabled()
                    || !pending.compareAndSet(current, null)) return;
            Bukkit.getScheduler().runTask(current.plugin, () -> {
                current.expiry.cancel();
                if (!current.active.getAsBoolean()) return;
                if (confirm) current.submit(response);
                else current.back.run();
            });
        }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(6)).build());
    }

    private void submit(DialogResponseView response) {
        int amount = original.getAmount();
        if (!enchantmentsOnly && limit(original) > 1) {
            Float value = response.getFloat("amount");
            if (value == null || !Float.isFinite(value) || value < 1 || value > limit(original)
                    || value != value.intValue()) {
                invalid();
                return;
            }
            amount = value.intValue();
        }
        // Only consume the server-generated field list. Never deserialize a stack, registry key or slot.
        Map<Enchantment, Integer> levels = new LinkedHashMap<>(originalLevels);
        for (int i = 0; i < choices.size(); i++) {
            Enchantment enchant = choices.get(i);
            int level = level(response, "e" + i, options(enchant));
            if (level < 0) {
                invalid();
                return;
            }
            if (level > 0) levels.put(enchant, level);
            else levels.remove(enchant);
        }
        var clash = enchantmentsOnly ? null : conflict(levels);
        if (clash != null) {
            plugin.audio.play(player, "error");
            open(amount, levels, clash);
            return;
        }
        ItemStack edited = original.clone();
        if (!enchantmentsOnly) edited.setAmount(amount);
        for (var enchant : choices) {
            int level = levels.getOrDefault(enchant, 0);
            if (level == originalLevels.getOrDefault(enchant, 0)) continue;
            if (level == 0) edited.removeEnchantment(enchant);
            else edited.addEnchantment(enchant, level);
        }
        if (enchantmentsOnly || valid(edited)) apply.accept(edited);
        else invalid();
    }

    static int level(DialogResponseView response, String key, LevelOptions options) {
        if (options.toggle()) {
            Boolean enabled = response.getBoolean(key);
            return enabled == null ? -1 : enabled ? 1 : 0;
        }
        String selected = response.getText(key);
        for (int n : options.values()) {
            if (Integer.toString(n).equals(selected)) return n;
        }
        return -1;
    }

    private void invalid() {
        plugin.text.error(player, label("invalid"));
        back.run();
    }
}

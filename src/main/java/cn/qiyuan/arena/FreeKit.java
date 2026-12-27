package cn.qiyuan.arena;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

/** A private Vanilla duel snapshot. No action reads or replaces the player's inventory. */
final class FreeKit implements Listener {
    private static final String RESOURCE = "menus/free-kit.yml";
    private static final int PAGE_SIZE = 27;
    private final ArenaPlugin plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();
    boolean editing(Player p){
        Session session=sessions.get(p.getUniqueId());
        if(session==null||session.active())return session!=null;
        sessions.remove(p.getUniqueId(),session);
        return false;
    }
    private final Map<UUID, Snapshot> profiles = new HashMap<>();
    private YamlConfiguration menu;
    private List<String> categories;
    private List<Choice> choices;
    private List<Choice> brews;
    private Map<Material,Integer> brewingCategories;

    // Keep the original four shortcuts in their old slots. Both catalogues use the same templates.
    List<Choice> brews() { return brews; }
    static Map<String,String> brewNames(YamlConfiguration file) {
        var result = new LinkedHashMap<String,String>();
        for (String form : Objects.requireNonNull(file.getConfigurationSection("brewing.forms")).getKeys(false)) {
            Material material = Material.valueOf(form);
            if (!KitItems.POTION_FORMS.contains(material)) throw new IllegalArgumentException("未知药水类型：" + form);
            for (String id : Objects.requireNonNull(file.getConfigurationSection("brewing.types")).getKeys(false)) {
                PotionType.valueOf(id);
                result.put(form + "/" + id, file.getString("brewing.forms." + form) + " · " + file.getString("brewing.types." + id));
            }
        }
        for (String form : Objects.requireNonNull(file.getConfigurationSection("brewing.bottles")).getKeys(false)) {
            String name = file.getString("brewing.bottles." + form);
            if (form.equals("OMINOUS_BOTTLE")) {
                for (int n = 1; n <= 5; n++) result.put(form + "/" + n, name + " " + List.of("I","II","III","IV","V").get(n-1));
            } else result.put(form + "/", name);
        }
        return result;
    }


    private record Snapshot(String name, ItemStack[] contents) {
        boolean same(Snapshot other) {
            return name.equals(other.name) && Arrays.equals(contents, other.contents);
        }
    }

    record Choice(String id, int category, String name, ItemStack item) {
        boolean matches(String query) {
            return query.isEmpty() || (name + " " + id + " " + item.getType().name()
                    + (item.getItemMeta() instanceof PotionMeta meta ? " " + meta.getBasePotionType() : ""))
                    .toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
        }
    }

    FreeKit(ArenaPlugin plugin) {
        this.plugin = plugin;
        reload();
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    void reload() {
        if (!new File(plugin.getDataFolder(), RESOURCE).isFile()) plugin.saveResource(RESOURCE, false);
        YamlConfiguration next = plugin.files.read(RESOURCE);
        String previous = next.saveToString();
        try (var input = Objects.requireNonNull(plugin.getResource(RESOURCE))) {
            var defaults = new YamlConfiguration();
            defaults.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            FilesConfig.merge(next, defaults);
        } catch (IOException | InvalidConfigurationException ex) {
            throw new IllegalStateException("无法读取原版配装菜单", ex);
        }
        var filters = new ArrayList<>(next.getStringList("categories"));
        int formIndex = filters.size();
        for (String form : next.getConfigurationSection("brewing.forms").getKeys(false))
            filters.add(next.getString("brewing.forms." + form));
        var variants = new ArrayList<Choice>();
        Map<Material,Integer> formCategories = new LinkedHashMap<>();
        for (var definition : brewNames(next).entrySet()) {
            String[] pair = definition.getKey().split("/", -1);
            Material form = Material.valueOf(pair[0]);
            if (!plugin.menus.allowed(form)) continue;
            var properties = new HashMap<String,Object>();
            properties.put("material", form.name());
            int category = 4;
            if (KitItems.POTION_FORMS.contains(form)) {
                properties.put("potion", pair[1]);
                category = formIndex + new ArrayList<>(next.getConfigurationSection("brewing.forms").getKeys(false)).indexOf(pair[0]);
                formCategories.put(form,category);
            } else if (form == Material.OMINOUS_BOTTLE) properties.put("omen-level",Integer.parseInt(pair[1]));
            variants.add(new Choice(definition.getKey(),category,definition.getValue(),KitItems.parse(properties,0).create()));
        }
        var entries = new ArrayList<Choice>();
        for (String id : Objects.requireNonNull(next.getConfigurationSection("catalog")).getKeys(false)) {
            var row = next.getStringList("catalog." + id);
            if (row.size() < 3) throw new IllegalArgumentException("原版物品库条目不完整：" + id);
            int category = Integer.parseInt(row.get(0));
            Material type = Material.matchMaterial(row.get(1));
            if (type == null || !type.isItem() || type.isAir() || category < 1 || category >= filters.size())
                throw new IllegalArgumentException("原版物品库分类或材质错误：" + id);
            if (!plugin.menus.allowed(type)) continue;
            ItemStack item = new ItemStack(type);
            if (item.getItemMeta() instanceof PotionMeta potion) {
                if (row.size()<4) throw new IllegalArgumentException("缺少原版药水配方："+id);
                potion.setBasePotionType(PotionType.valueOf(row.get(3)));
                item.setItemMeta(potion);
            } else if (item.getItemMeta() instanceof FireworkMeta rocket) {
                rocket.setPower(1);
                item.setItemMeta(rocket);
            }
            entries.add(new Choice(id, category, row.get(2), item));
        }
        for (var variant : variants) {
            if (entries.stream().noneMatch(c -> c.item().isSimilar(variant.item()))) entries.add(variant);
        }
        brews = List.copyOf(variants);
        brewingCategories = Map.copyOf(formCategories);
        if (!previous.equals(next.saveToString())) plugin.files.save(RESOURCE, next);
        menu = next;
        categories = List.copyOf(filters);
        choices = List.copyOf(entries);
        profiles.clear();
    }

    String label(String path) {
        return Objects.requireNonNull(menu.getString(path), path);
    }

    String name(Player player) {
        return profile(player).name();
    }

    ItemStack[] saved(Player player) {
        return Games.cloneItems(profile(player).contents());
    }

    private String path(UUID owner) {
        return "free-kits/" + owner + ".yml";
    }

    private Snapshot profile(Player viewer) {
        UUID owner = viewer.getUniqueId();
        Snapshot stored = profiles.get(owner);
        if (stored != null) return stored;
        if (new File(plugin.getDataFolder(), path(owner)).isFile()) {
            try {
                YamlConfiguration data = plugin.files.read(path(owner));
                String name = clean(data.getString("name", ""));
                var list = Objects.requireNonNull(data.getList("items"));
                if (list.size() != 41 || name.isBlank() || name.length() > 22)
                    throw new IllegalArgumentException("配装格式错误");
                ItemStack[] items = KitItems.read(list);
                validate(items);
                stored = new Snapshot(name, items);
                profiles.put(owner, stored);
                return stored;
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("读取原版配装失败 " + owner + "：" + ex.getMessage());
                plugin.text.error(viewer, label("messages.recovered"));
            }
        }
        return new Snapshot(label("default-name"), Games.cloneItems(plugin.loadouts.base("vanilla")));
    }

    static boolean fits(int slot, Material type) {
        if (slot < 0 || slot >= 41) return false;
        if (type == null || slot < 36 || slot == 40) return true;
        return switch (slot) {
            case 36 -> type.name().endsWith("_BOOTS");
            case 37 -> type.name().endsWith("_LEGGINGS");
            case 38 -> type.name().endsWith("_CHESTPLATE") || type == Material.ELYTRA;
            case 39 -> type.name().endsWith("_HELMET");
            default -> false;
        };
    }

    private void validate(ItemStack[] items) {
        ItemStack[] ownerPreset=plugin.loadouts.base("vanilla");
        boolean any = false;
        for (int i = 0; i < items.length; i++) {
            ItemStack stack = items[i];
            if (stack == null) continue;
            if (!fits(i, stack.getType())) throw new IllegalArgumentException(label("messages.bad-slot"));
            if (!FreeKitDialog.valid(stack)) throw new IllegalArgumentException(label("messages.bad-kit"));
            // Check native components (potions, rockets, etc.) against a clean template.
            // Only quantity and legal enchantments can differ. No cumulative budget.
            if (choices.stream().noneMatch(c -> sameTemplate(c.item(), stack))
                    && Arrays.stream(ownerPreset).filter(Objects::nonNull).noneMatch(t -> sameTemplate(t, stack)))
                throw new IllegalArgumentException(label("messages.bad-kit"));
            any = true;
        }
        if (!any) throw new IllegalArgumentException(label("messages.empty"));
    }

    private static boolean sameTemplate(ItemStack template, ItemStack stack) {
        if (template.getType() != stack.getType()) return false;
        var levels = stack.getEnchantments();
        if (levels.isEmpty() && template.getEnchantments().isEmpty()) return template.isSimilar(stack);
        ItemStack expected = template.clone();
        for (var enchant : template.getEnchantments().keySet()) expected.removeEnchantment(enchant);
        expected.addEnchantments(levels);
        return expected.isSimilar(stack);
    }

    static String clean(String text) {
        return text.replaceAll("[\\p{Cntrl}§&{}]", "").strip();
    }

    String slotName(int slot) {
        if (slot >= 36) return label("slots." + slot);
        return plugin.text.fill(label(slot < 9 ? "slots.hotbar" : "slots.bag"),
                Map.of("index", slot < 9 ? slot + 1 : slot - 8));
    }

    static int position(int slot) {
        if (slot < 0 || slot > 40) throw new IllegalArgumentException("槽位超出范围");
        return Loadouts.rawSlot(slot);
    }

    void open(Player p, Runnable back) {
        Menus.require(p, "arena.use");
        Menus.require(p, "arena.duel.crystal");
        Session session = new Session(p, back, profile(p));
        sessions.put(p.getUniqueId(), session);
        session.edit();
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        UUID owner = event.getPlayer().getUniqueId();
        sessions.remove(owner);
        profiles.remove(owner);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void opened(InventoryOpenEvent event) {
        UUID owner = event.getPlayer().getUniqueId();
        Session s = sessions.get(owner);
        if (s != null && !s.switching) sessions.remove(owner, s);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void closed(InventoryCloseEvent event) {
        UUID owner = event.getPlayer().getUniqueId();
        Session s = sessions.get(owner);
        if (s == null || s.switching || s.page == null || s.page != event.getInventory().getHolder()) return;
        if (event.getReason() != InventoryCloseEvent.Reason.PLAYER) {
            sessions.remove(owner, s);
            return;
        }
        Runnable escape = s.escape;
        s.page = null;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (s.inLobbyView()) escape.run();
            else sessions.remove(owner, s);
        });
    }

    private final class Session {
        private final Player p;
        private final UUID owner;
        private final Runnable back;
        private final Room initialRoom;
        private final Deque<Snapshot> undo = new ArrayDeque<>();
        private Snapshot original, draft;
        private Menus.Page page;
        private Runnable escape;
        private boolean switching;
        private int selected, index, filter, moving = -1;
        private String query = "";
        private int dialogId;

        Session(Player p, Runnable back, Snapshot load) {
            this.p = p;
            this.owner = p.getUniqueId();
            this.back = back;
            this.initialRoom = plugin.games.room(p);
            draft = original = load;
        }

        boolean active() {
            return sessions.get(owner) == this && p.isOnline() && !p.isDead()
                    && plugin.games.room(p) == initialRoom
                    && (initialRoom == null || initialRoom.waiting() || Games.onlyWatching(initialRoom, owner))
                    && p.hasPermission("arena.use") && p.hasPermission("arena.duel.crystal");
        }

        boolean inLobbyView() {
            var type = p.getOpenInventory().getType();
            return active() && (type == InventoryType.CRAFTING || type == InventoryType.CREATIVE);
        }

        Menus.Page create(String view, Map<String, ?> values) {
            var next = new Menus.Page(owner, "free-kit-" + view);
            next.titleValues = new HashMap<>(values);
            next.title = plugin.text.render(label("titles." + view), values);
            next.inventory = Bukkit.createInventory(next, 54, next.title);
            return next;
        }

        void show(Menus.Page next, Runnable onEscape) {
            if (!active()) return;
            switching = true;
            try {
                plugin.menus.show(p, next);
                // Menus.show may refresh the existing holder instead of opening a new one.
                if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page shown
                        && shown.owner.equals(owner) && shown.kind.equals(next.kind)) {
                    page = shown;
                    escape = onEscape;
                } else sessions.remove(owner, this);
            } finally {
                switching = false;
            }
        }

        void put(Menus.Page view, int slot, ItemStack icon, Consumer<InventoryClickEvent> action) {
            plugin.menus.put(view, slot, icon, event -> {
                if (active() && page == p.getOpenInventory().getTopInventory().getHolder()) action.accept(event);
            });
        }

        ItemStack button(String key, Map<String, ?> values) {
            String path = "buttons." + key;
            return plugin.menus.item(Material.valueOf(label(path + ".material")), label(path + ".name"),
                    menu.getStringList(path + ".lore"), values);
        }

        void button(Menus.Page view, int slot, String key, Runnable action) {
            put(view, slot, button(key, Map.of("slot", slotName(selected))), e -> action.run());
        }

        ItemStack icon(ItemStack stack, String title, String lore, Map<String, ?> vars) {
            var display = stack.clone();
            var meta = display.getItemMeta();
            meta.displayName(plugin.text.render(label("texts." + title), vars).decoration(TextDecoration.ITALIC, false));
            var lines = new ArrayList<Component>();
            for (String line : menu.getStringList("texts." + lore))
                lines.add(plugin.text.render(line, vars).decoration(TextDecoration.ITALIC, false));
            meta.lore(lines);
            display.setItemMeta(meta);
            return display;
        }

        boolean dirty() { return !draft.same(original); }

        void update(Snapshot next) {
            if (!draft.same(next)) {
                if (undo.size() == 36) undo.removeFirst();
                undo.addLast(draft);
                draft = next;
            }
            moving = -1;
            edit();
        }

        void replace(ItemStack stack) {
            var items = draft.contents().clone();
            items[selected] = stack == null ? null : stack.clone();
            update(new Snapshot(draft.name(), items));
        }

        void edit() {
            var view = create("editor", Map.of("state", dirty() ? label("dirty") : ""));
            for (int i = 0; i < 41; i++) {
                int slot = i;
                var stack = draft.contents()[slot];
                String lore = moving >= 0 ? (slot == moving ? "cancel-lore" : "moving-lore")
                        : stack == null ? "empty-lore" : "item-lore";
                var vars = Map.of("slot", slotName(slot), "source", slotName(Math.max(moving, 0)),
                        "item", stack == null ? label("texts.empty") : displayName(stack));
                ItemStack base = stack == null ? button("empty", vars) : stack;
                if (stack == null && slot < 36) base = new ItemStack(Material.GLASS_PANE);
                var display = icon(base,
                        slot == selected ? "selected" : "item", lore, vars);
                if (slot == selected) display.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
                put(view, position(slot), display, e -> select(slot, e));
            }
            if (draft.contents()[selected] != null) {
                button(view, 6, moving < 0 ? "move" : "cancel-move", () -> {
                    moving = moving < 0 ? selected : -1;
                    edit();
                });
                button(view, 8, "settings", this::advanced);
                button(view, 50, "clear", () -> replace(null));
            } else plugin.menus.put(view, 50, button("clear-empty", Map.of("slot", slotName(selected))), null);
            button(view, 7, "catalog", this::openCatalog);
            button(view, 45, "back", this::leave);
            if (!undo.isEmpty()) put(view, 47, button("undo", Map.of("count", undo.size())), e -> {
                draft = undo.removeLast();
                moving = -1;
                edit();
            });
            long used = Arrays.stream(draft.contents()).filter(Objects::nonNull).count();
            put(view, 49, button("name", Map.of("name", draft.name(), "used", used)), e -> ask(true));
            button(view, 51, "restore", () -> confirm(true));
            put(view, 53, button("save", Map.of("name", draft.name(),
                    "state", label(dirty() ? "messages.dirty" : "messages.clean"))), e -> save(false));
            show(view, this::leave);
        }

        String displayName(ItemStack stack) {
            if (KitItems.POTION_FORMS.contains(stack.getType()) || stack.getType() == Material.OMINOUS_BOTTLE)
                for (Choice choice : choices) if (choice.item().isSimilar(stack)) return choice.name();
            return plugin.itemNames.getOrDefault(stack.getType().name(), stack.getType().name());
        }

        void select(int slot, InventoryClickEvent click) {
            if (moving >= 0) {
                if (slot == moving) {
                    moving = -1;
                    edit();
                    return;
                }
                var items = draft.contents().clone();
                if (!fits(slot, items[moving].getType()) || !fits(moving, items[slot] == null ? null : items[slot].getType()))
                    throw new IllegalArgumentException(label("messages.bad-slot"));
                var from = items[moving];
                items[moving] = items[slot];
                items[slot] = from;
                selected = slot;
                update(new Snapshot(draft.name(), items));
                return;
            }
            selected = slot;
            if (click.isShiftClick()) replace(null);
            else if (draft.contents()[slot] == null) openCatalog();
            else if (click.isRightClick()) advanced();
            else edit();
        }

        void openCatalog() {
            moving = -1;
            if (selected >= 36 && selected < 40) {
                query = "";
                filter = 0;
            }
            index = 0;
            catalog();
        }

        void catalog() {
            if (filter >= categories.size()) filter = 0;
            var found = choices.stream().filter(c -> (filter == 0 || filter == c.category() || brewingCategories.getOrDefault(c.item().getType(),-1) == filter)
                    && fits(selected, c.item().getType()) && c.matches(query)).toList();
            int pages = Math.max(1, (found.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            index = Math.clamp(index, 0, pages - 1);
            var view = create("catalog", Map.of("slot", slotName(selected), "page", index + 1, "pages", pages));
            view.pageIndex = index;
            view.pageCount = pages;
            view.previousSlot = 36;
            view.nextSlot = 44;
            if (draft.contents()[selected] != null) {
                var current = draft.contents()[selected];
                put(view, 4, icon(current, "selected", "selected-lore",
                        Map.of("slot", slotName(selected), "item", displayName(current))), e -> advanced());
            }
            put(view, 7, button("filter", Map.of("category", categories.get(filter),
                    "choices", String.join(" · ", categories))), e -> {
                filter = Math.floorMod(filter + (e.isRightClick() ? -1 : 1), categories.size());
                index = 0;
                catalog();
            });
            put(view, 8, button("search", Map.of("query", query.isEmpty() ? "—" : query, "count", found.size())), e -> {
                if (e.isRightClick()) {
                    query = "";
                    index = 0;
                    catalog();
                } else ask(false);
            });
            int start = index * PAGE_SIZE;
            for (int i = start; i < Math.min(found.size(), start + PAGE_SIZE); i++) {
                Choice c = found.get(i);
                int max = c.item().getMaxStackSize();
                var current = draft.contents()[selected];
                boolean same = current != null && (current.getType() == c.item().getType())
                        && (!(current.getItemMeta() instanceof PotionMeta) && current.getType()!=Material.OMINOUS_BOTTLE || c.item().isSimilar(current));
                var vars = Map.of("item", c.name(), "slot", slotName(selected), "amount", max);
                put(view, 9 + i - start, icon(c.item(), "choice", same ? "selected-lore" : "choice-lore", vars), e -> {
                    if (same) advanced();
                    else {
                        ItemStack item = c.item().clone();
                        item.setAmount(max);
                        replace(item);
                    }
                });
            }
            if (found.isEmpty()) button(view, 22, "no-results", () -> {
                query = "";
                filter = 0;
                index = 0;
                catalog();
            });
            if (index > 0) button(view, view.previousSlot, "previous", () -> { index--; catalog(); });
            if (index + 1 < pages) button(view, view.nextSlot, "next", () -> { index++; catalog(); });
            button(view, 45, "back", this::edit);
            show(view, this::edit);
        }

        void advanced() {
            var current = draft.contents()[selected];
            if (current == null) return;
            moving = -1;
            int token = ++dialogId;
            page = null;
            p.closeInventory();
            try {
                FreeKitDialog.show(plugin, p, current.clone(), slotName(selected),
                        () -> token == dialogId && inLobbyView(), item -> {
                            if (token != dialogId || !inLobbyView()) return;
                            ++dialogId;
                            replace(item);
                        }, () -> {
                            if (token != dialogId || !inLobbyView()) return;
                            ++dialogId;
                            edit();
                        });
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("打开原版物品设置失败：" + ex);
                plugin.text.error(p, label("dialog.invalid"));
                edit();
            }
        }

        void ask(boolean rename) {
            page = null;
            Runnable cancel = rename ? this::edit : this::catalog;
            plugin.input.ask(p, label(rename ? "messages.rename" : "messages.search"), text -> {
                if (!inLobbyView()) return;
                String value = clean(text);
                if (rename) {
                    if (value.isBlank() || value.length() > 22)
                        throw new IllegalArgumentException(label("messages.bad-name"));
                    update(new Snapshot(value, draft.contents()));
                } else {
                    if (value.length() > 32) throw new IllegalArgumentException(label("messages.bad-search"));
                    query = value;
                    index = 0;
                    catalog();
                }
            }, () -> { if (inLobbyView()) cancel.run(); });
        }

        void save(boolean exit) {
            validate(draft.contents());
            var data = new YamlConfiguration();
            data.set("name", draft.name());
            data.set("items", Arrays.asList(draft.contents()));
            try {
                plugin.files.save(path(owner), data);
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("保存原版配装失败 " + owner + "：" + ex.getMessage());
                plugin.text.error(p, label("messages.failed"));
                return;
            }
            plugin.loadouts.storeOrder(p,"vanilla-free",Loadouts.identity());
            profiles.put(owner, draft);
            original = draft;
            moving = -1;
            plugin.text.ok(p, label("messages.saved"));
            if (exit) finish();
            else edit();
        }

        void leave() {
            if (moving >= 0) {
                moving = -1;
                edit();
            } else if (dirty()) confirm(false);
            else finish();
        }

        void confirm(boolean reset) {
            var view = create(reset ? "reset" : "leave", Map.of());
            if (reset) {
                button(view, 29, "reset", () ->
                        update(new Snapshot(draft.name(), Games.cloneItems(plugin.loadouts.base("vanilla")))));
                button(view, 33, "cancel", this::edit);
            } else {
                button(view, 29, "save-exit", () -> save(true));
                button(view, 33, "discard", this::finish);
            }
            button(view, 49, "continue", this::edit);
            show(view, this::edit);
        }

        void finish() {
            if (sessions.remove(owner, this)) back.run();
        }
    }
}

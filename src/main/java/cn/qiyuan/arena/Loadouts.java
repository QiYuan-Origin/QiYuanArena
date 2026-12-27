package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.IntStream;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;

/** A layout stores only destination -> original slot numbers. Menu stacks never enter a player's inventory. */
final class Loadouts implements Listener {
    static final String ROGUE = "rogue-draft", PIT = "kakeng";
    static final List<String> KITS = List.of("vanilla", "sword", "axe", "uhc", "pot", "neth", "smp", "mace", "team", "flash", "spearmace", "cart", "spear", "legacy",
            BedWars.KIT, BedWars.ITEMS, PIT, ROGUE);
    private static final String MENU = "menus/layouts.yml";
    private static final int SIZE = 41;
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD};
    private final ArenaPlugin plugin;
    private final NamespacedKey cursorKey, slotKey;
    private YamlConfiguration menu;
    private final Map<UUID,Editor> active = new HashMap<>();

    Loadouts(ArenaPlugin plugin) {
        this.plugin = plugin;
        cursorKey = new NamespacedKey(plugin, "layout-cursor");
        slotKey = new NamespacedKey(plugin, "layout-slot");
        reload();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    void reload() {
        if (!new File(plugin.getDataFolder(), MENU).isFile()) plugin.saveResource(MENU, false);
        var current = plugin.files.read(MENU);
        try (var input = Objects.requireNonNull(plugin.getResource(MENU))) {
            var defaults = new YamlConfiguration();
            defaults.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            String previous = current.saveToString();
            FilesConfig.merge(current, defaults);
            if (!previous.equals(current.saveToString())) plugin.files.save(MENU, current);
        } catch (IOException | InvalidConfigurationException ex) {
            throw new IllegalStateException("无法加载装备排布菜单。", ex);
        }
        // Even noncanonical keys from old layout files cannot supply labels or slots.
        var kits = current.getConfigurationSection("kits");
        if (kits != null) for (String id : kits.getKeys(false)) if (retired(id)) kits.set(id, null);
        menu = current;
    }

    // Keep retired identifiers reserved even when an old kits.yml publishes them as custom kits.
    static boolean retired(String raw) {
        if (raw == null) return false;
        String id = raw.strip().toLowerCase(Locale.ROOT);
        if (id.startsWith("custom:") || id.startsWith("duo:")) id = id.substring(id.indexOf(':') + 1);
        return id.equals("hop") || id.equals("hoplite") || id.startsWith("hop-") || id.startsWith("hop_")
                || id.startsWith("hoplite-") || id.startsWith("hoplite_");
    }

    static String key(String id) {
        String value=id.toLowerCase(Locale.ROOT);
        return "crystal".equals(value) ? "vanilla" : value;
    }

    static boolean flash(String key) {
        return key != null && ("flash".equals(key) || key.startsWith("flash-")
                && FlashRules.LOADOUTS.contains(key.substring("flash-".length()))
                && !"flash-standard".equals(key));
    }
    static String flashId(String key) {
        if (!flash(key)) throw new IllegalArgumentException("闪光装备方案不存在。");
        return "flash".equals(key) ? "standard" : key.substring("flash-".length());
    }
    static String flashKey(String id) { return FlashRules.presetKey(id); }
    static boolean fixedMatch(String id) { return ROGUE.equals(id) || PIT.equals(id); }
    static boolean layoutChoice(String id) { return !retired(id) && !"team".equals(id) && !ROGUE.equals(id); }
    static boolean known(String kit) { return flash(kit) || LegacyKits.contains(kit) || KITS.contains(kit); }
    // MatchFlow's static key helpers share this immutable index within the plugin class loader.
    // Only validated, published custom entries join the index. Never promote a custom Kit
    // to "known": that would make the editor save it as an override of a built-in template.
    private static volatile List<String> published = List.of();
    static void publish(org.bukkit.configuration.ConfigurationSection config) {
        var kits=config.getConfigurationSection("kits");
        var ids=new java.util.ArrayList<String>();
        if(kits!=null) for(String id:kits.getKeys(false)){
            if(!id.matches("[a-z0-9_-]{1,32}")||!Menus.selectableAdminKit(id)||Menus.reservedKit(id)
                    ||!kits.getBoolean(id+".arena-playable",true))continue;
            var items=kits.getList(id+".items",List.of());
            if(items.isEmpty())continue;
            try{
                if(Arrays.stream(KitItems.read(items,id)).anyMatch(item->!empty(item)))ids.add(id);
            }catch(RuntimeException invalid){
                org.bukkit.Bukkit.getLogger().warning("[Arena] 自定义 Kit "+id+" 物品无效，已跳过匹配："+invalid.getMessage());
            }
        }
        published=List.copyOf(ids);
    }
    static boolean registered(String kit){return known(kit)||published.contains(kit);}
    static boolean playableKey(String kit){return playableKey(kit,published);}
    static boolean playableKey(String kit,List<String> custom){return !retired(kit)&&(known(kit)||custom.contains(kit))&&!"team".equals(kit);}
    List<String> playableKits(){return published;}
    boolean playable(String kit){return playableKey(kit);}
    List<String> choices(){ return choices(published); }
    static List<String> choices(List<String> custom){
        var all=new java.util.ArrayList<>(KITS);
        for(String kit:LegacyKits.ALL)if(!kit.equals(LegacyKits.CLASSIC))all.add(kit);
        for(String kit:custom)if(!retired(kit))all.add(kit);
        return all;
    }
    String name(String kit) {
        if(LegacyKits.contains(kit))return plugin.files.menus.getString("arena."+LegacyKits.path(kit)+".name",kit);
        if(!known(kit)&&registered(kit))return plugin.files.kits.getString("kits."+kit+".display-name",kit);
        return flash(kit)?plugin.flash.name(flashId(kit)):menu.getString("kits." + key(kit) + ".name", kit);
    }

    private NamespacedKey dataKey(String kit, String field) {
        return new NamespacedKey(plugin, "layout." + key(kit) + "." + field);
    }

    // Before the split both selectors wrote the same PDC fields. Read those fields
    // only until this player saves an independent 1.8 layout or name.
    static <T> T savedValue(String kit, java.util.function.Function<String,T> read) {
        String id = key(kit);
        T value = read.apply(id);
        if (value != null) return value;
        return switch (id) {
            case BedWars.LEGACY -> read.apply(BedWars.KIT);
            case BedWars.LEGACY_ITEMS -> read.apply(BedWars.ITEMS);
            default -> null;
        };
    }

    String name(Player player, String kit) {
        String fallback = plugin.text.fill(text("default-name"), Map.of("kit", name(kit)));
        var data = player.getPersistentDataContainer();
        return Objects.requireNonNullElse(savedValue(kit, id -> data.get(dataKey(id, "name"), PersistentDataType.STRING)), fallback);
    }

    ItemStack[] base(String kit) {
        String k = key(kit);
        // A draft is always a fresh run. Never apply a saved template or an old custom Kit with the same ID.
        if (ROGUE.equals(k)) {
            var start = new ItemStack[SIZE];
            start[0] = new ItemStack(Material.WOODEN_AXE);
            return start;
        }
        ItemStack[] items = flash(k) ? plugin.flash.kit(flashId(k)) : switch (k) {
            case LegacyKits.POT -> StudioKits.apply(plugin,plugin.files.studio,k,base("pot"));
            case "sword" -> StudioKits.apply(plugin,plugin.files.studio,k,plugin.duels.swordKit());
            case "vanilla" -> plugin.games.kit("crystal");
            default -> {
                if (!registered(k)) throw new IllegalArgumentException(text("missing"));
                yield plugin.games.kit(k);
            }
        };
        if (items.length != SIZE || Arrays.stream(items).allMatch(Loadouts::empty))
            throw new IllegalArgumentException(text("missing"));
        return items;
    }

    ItemStack[] personal(Player player, String kit) { return layout(player, kit, base(kit)); }

    // Only change the player's issued copy, before SlotMemory records its source materials.
    // The stock template, Studio overrides and personal permutations stay team-independent.
    static void bedWarsColors(ItemStack[] items,int team) {
        Material wool=switch(team){
            case 0 -> Material.RED_WOOL;
            case 1 -> Material.BLUE_WOOL;
            default -> throw new IllegalArgumentException("起床战争仅支持红蓝两队。");
        };
        var color=Room.waypointColor(team);
        for(int i=0;i<items.length;i++){
            ItemStack item=items[i];
            if(empty(item))continue;
            Material type=item.getType();
            if(type.name().endsWith("_WOOL")){
                if(type!=wool)items[i]=item.withType(wool);
            }else if(type==Material.LEATHER_HELMET||type==Material.LEATHER_CHESTPLATE
                    ||type==Material.LEATHER_LEGGINGS||type==Material.LEATHER_BOOTS){
                item.editMeta(LeatherArmorMeta.class,meta->meta.setColor(color));
            }
        }
    }

    ItemStack[] layout(org.bukkit.OfflinePlayer player, String kit, ItemStack[] source) {
        if (source.length != SIZE) throw new IllegalArgumentException(text("invalid"));
        if (kit == null || ROGUE.equals(key(kit)) || (!registered(key(kit))&&!kit.equals("vanilla-free"))) return Games.cloneItems(source);
        int[] slots = read(player, kit, source);
        ItemStack[] result = new ItemStack[SIZE];
        for (int i = 0; i < SIZE; i++) {
            ItemStack item = source[slots[i]];
            result[i] = item == null ? null : item.clone();
        }
        return result;
    }

    static int[] identity() { return IntStream.range(0, SIZE).toArray(); }

    static boolean permutation(int[] slots) {
        if (slots == null || slots.length != SIZE) return false;
        boolean[] seen = new boolean[SIZE];
        for (int src : slots) {
            if (src < 0 || src >= SIZE || seen[src]) return false;
            seen[src] = true;
        }
        return true;
    }

    private static boolean empty(ItemStack item) { return item == null || item.isEmpty(); }

    static boolean valid(int[] slots, ItemStack[] source) {
        if (!permutation(slots)) return false;
        for (int dest = 36; dest < 40; dest++) {
            ItemStack item = source[slots[dest]];
            if (slots[dest] == dest || empty(item)) continue;
            var equippable = item.getData(DataComponentTypes.EQUIPPABLE);
            if (equippable == null || equippable.slot() != ARMOR[dest - 36] || item.getAmount() != 1) return false;
        }
        return true;
    }

    void storeOrder(Player player,String kit,int[] slots){
        if (ROGUE.equals(key(kit))) return;
        if(!permutation(slots))throw new IllegalArgumentException(text("invalid"));
        var data=player.getPersistentDataContainer();
        // Freeze the pre-split layout before the first modern edit. Otherwise
        // even a brand new modern save would become the default for 1.8.
        if(BedWars.modern(kit)){
            String legacy=BedWars.KIT.equals(kit)?BedWars.LEGACY:BedWars.LEGACY_ITEMS;
            var orderKey=dataKey(legacy,"slots");
            if(!data.has(orderKey,PersistentDataType.INTEGER_ARRAY)){
                int[] previous=data.get(dataKey(kit,"slots"),PersistentDataType.INTEGER_ARRAY);
                data.set(orderKey,PersistentDataType.INTEGER_ARRAY,permutation(previous)?previous.clone():identity());
            }
            var nameKey=dataKey(legacy,"name");
            if(!data.has(nameKey,PersistentDataType.STRING)){
                String previous=data.get(dataKey(kit,"name"),PersistentDataType.STRING);
                String fallback=plugin.text.fill(text("default-name"),Map.of("kit",name(legacy)));
                data.set(nameKey,PersistentDataType.STRING,Objects.requireNonNullElse(previous,fallback));
            }
        }
        data.set(dataKey(kit,"slots"),PersistentDataType.INTEGER_ARRAY,slots.clone());
    }

    int[] read(org.bukkit.OfflinePlayer player, String kit, ItemStack[] source) {
        if (ROGUE.equals(key(kit))) return identity();
        var data = player.getPersistentDataContainer();
        int[] stored = savedValue(kit, id -> {
            var key = dataKey(id, "slots");
            return data.has(key, PersistentDataType.INTEGER_ARRAY) ? data.get(key, PersistentDataType.INTEGER_ARRAY) : null;
        });
        return LegacyHands.order(kit, source, valid(stored, source) ? stored.clone() : identity());
    }

    ItemStack[] preview(Player player, String kit) { return layout(player, kit, previewBase(player, key(kit))); }

    private ItemStack[] previewBase(Player player, String kit) {
        if (flash(kit)) return base(kit);
        ItemStack[] items = base(kit);
        StudioKits.personalize(player,items);
        if (LegacyKits.contains(kit)) {
            items = Games.cloneItems(items);
            for (var item : items) if (!empty(item)) LegacyCombat.prepareWeapon(item);
        }
        return items;
    }

    void choose(Player player, Runnable back) {
        Menus.require(player, "arena.use");
        var page = new Menus.Page(player.getUniqueId(), "layout-choose");
        page.title = plugin.text.parse(menu.getString("titles.choose", ""));
        page.inventory = Bukkit.createInventory(page, 54, page.title);
        kitChoices(page, player, "", "", (k, previous) -> open(player, k, previous), () -> choose(player, back));
        plugin.menus.back(page, player, back);
        plugin.menus.show(player, page);
    }

    // Keep the published Studio order. Older owners may already use the new
    // logical slots for another Kit, a decoration or a copied action.
    static Map<String,Integer> selectorSlots(Menus.Page page, YamlConfiguration menu, Studio.PageStyle style) {
        var rows = style.field("rows");
        int visible = rows == null ? 54 : rows.getInt("rows", 6) * 9;
        int[] order = page.order = Studio.order(style.field("order"), 54);
        int back = Studio.indexOfSlot(order, 49);
        if (back >= visible) {
            order[back] = order[visible - 5];
            order[visible - 5] = 49;
        }
        var slots = new LinkedHashMap<String,Integer>();
        var used = new HashSet<Integer>();
        used.add(49);
        for (String kit : KITS) {
            if (!layoutChoice(kit)) continue; // Legacy saved layouts remain readable.
            int n = menu.getInt("kits." + kit + ".slot", -1);
            int physical = Studio.indexOfSlot(order, n);
            if (physical < 0 || physical >= visible || used.contains(n)) continue;
            var patch = style.slot(n);
            if ((BedWars.modern(kit) || kit.equals(LegacyKits.CLASSIC) || PIT.equals(kit)) && patch != null
                    && (patch.getBoolean("deleted") || patch.getBoolean("decoration") || patch.contains("source")
                    || Studio.TRIGGERS.stream().anyMatch(key -> !patch.getString(key, "native").equals("native")))) continue;
            slots.put(kit, n);
            used.add(n);
        }
        for (String kit : KITS) {
            if (!layoutChoice(kit) || slots.containsKey(kit)) continue;
            int target = -1;
            for (int i = 0; i < visible; i++) {
                int n = order[i];
                if (used.contains(n) || style.slot(n) != null) continue;
                target = n;
                if (!Studio.border(i, visible)) break;
            }
            if (target < 0) throw new IllegalArgumentException("请在排布菜单中为 Kit 留出可用的空格。");
            slots.put(kit, target);
            used.add(target);
        }
        return slots;
    }

    private void kitChoices(Menus.Page page, Player player, String current, String title,
                            java.util.function.BiConsumer<String,Runnable> select, Runnable reopen) {
        var style = Studio.pageStyle(plugin.files.studio, page.studioId, page.pageIndex, 54);
        for (var choice : selectorSlots(page, menu, style).entrySet()) {
            String k = choice.getKey();
            if (PIT.equals(k) && !player.hasPermission(MatchFlow.permission(k))) continue;
            String path = "kits." + k;
            boolean here = k.equals(LegacyKits.parent(current));
            var vars = Map.of("kit", k.equals(LegacyKits.CLASSIC)?menu.getString(path+".name"):name(k), "label", menu.getString(path + ".label", ""),
                    "name", here ? title : name(player, k));
            var lore = new java.util.ArrayList<>(menu.getStringList(here ? "texts.selected-lore" : "texts.other-lore"));
            if (k.equals("flash")) lore.addFirst("&7" + plugin.files.menus.getString("arena.kits."+k+".detail",""));
            int slot=choice.getValue();
            var icon = plugin.menus.adminKitDisplay(page,slot,k,new ItemStack(material(path)),
                    text(here ? "selected-kit" : "other-kit"),lore,vars);
            if (here) icon.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
            put(page, slot, icon, () -> {
                if (k.equals("flash")) plugin.lobby.flashPicker(player,select,reopen,ArenaLobby.FlashUse.LAYOUT,current);
                else if(k.equals(LegacyKits.CLASSIC))plugin.lobby.legacyPicker(player,select,reopen,ArenaLobby.FlashUse.LAYOUT,current);
                else select.accept(k,reopen);
            });
        }
    }

    void open(Player player, String kit, Runnable back) {
        Menus.require(player, "arena.use");
        String k = key(kit);
        if (ROGUE.equals(k)) throw new IllegalArgumentException(text("draft-locked"));
        if (!registered(k)) throw new IllegalArgumentException(text("missing"));
        if (PIT.equals(k) || !known(k)) Menus.require(player,MatchFlow.permission(k));
        new Editor(player, k, back).show();
    }

    private String text(String key) { return Objects.requireNonNull(menu.getString("texts." + key)); }

    static int rawSlot(int slot) {
        if (slot < 0 || slot >= SIZE) throw new IllegalArgumentException("装备槽位超出范围。");
        if (slot < 9) return 36 + slot;
        if (slot < 36) return slot;
        return slot == 40 ? 4 : 39 - slot;
    }

    static int equipmentSlot(int logical) {
        if (logical >= 0 && logical < 4) return 39 - logical;
        if (logical == 4) return 40;
        if (logical >= 9 && logical < 36) return logical;
        if (logical >= 36 && logical < 45) return logical - 36;
        return -1;
    }

    // Both the native click and drag paths must point at the same logical Kit entry.
    void markSlot(Menus.Page page, int raw, int logical, ItemStack icon, boolean filled) {
        int slot = equipmentSlot(logical);
        if (slot < 0) return;
        page.layoutSlots.put(raw,slot);
        icon.editMeta(m -> m.getPersistentDataContainer().set(slotKey, PersistentDataType.BYTE,
                filled ? (byte)2 : (byte)1));
    }

    private String position(int slot) {
        if (slot >= 36) return menu.getStringList("positions.names").get(slot - 36);
        return plugin.text.fill(menu.getString(slot < 9 ? "positions.hotbar" : "positions.storage", ""),
                Map.of("n", slot < 9 ? slot + 1 : slot - 8));
    }

    private Material material(String path) {
        var material = Material.matchMaterial(menu.getString(path + ".material", ""));
        if (material == null || !material.isItem() || material.isAir()) throw new IllegalArgumentException("无效的排布菜单物品：" + path);
        return material;
    }

    private ItemStack button(String path, Map<String,?> vars) {
        return plugin.menus.item(material(path), menu.getString(path + ".name", ""), menu.getStringList(path + ".lore"), vars);
    }

    private void put(Menus.Page page, int slot, ItemStack icon, Runnable action) {
        plugin.menus.put(page, slot, icon, e -> {
            if (e.getClick() == ClickType.LEFT || e.getClick() == ClickType.RIGHT) action.run();
        });
    }

    private void control(Menus.Page page, String id, Map<String,?> vars, Runnable action) {
        var path = "buttons." + id;
        put(page, menu.getInt(path + ".slot"), button(path, vars), action);
    }

    private record Undo(int[] slots, String name) {}

    private final class Editor {
        private final Player player;
        private final String kit;
        private final Runnable back;
        private final ItemStack[] original;
        private final ArrayDeque<Undo> undo = new ArrayDeque<>();
        private int[] slots, saved;
        private String title, savedTitle;
        private int selected = -1;
        private Menus.Page current;

        Editor(Player player, String kit, Runnable back) {
            this.player = player;
            this.kit = kit;
            this.back = back;
            original = previewBase(player, kit);
            slots = read(player, kit, original);
            saved = slots.clone();
            savedTitle = title = name(player, kit);
        }

        private Menus.Page page(String id, int size) {
            var page = new Menus.Page(player.getUniqueId(), "layout-" + id);
            page.title = plugin.text.render(menu.getString("titles." + id, ""), Map.of("kit", name(kit)));
            page.inventory = Bukkit.createInventory(page, size, page.title);
            return page;
        }

        private void display(Menus.Page page) {
            plugin.menus.show(player, page);
            // Menus.show can redraw an existing inventory in place. Track its real holder, not the temporary page.
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page top
                    && top.owner.equals(player.getUniqueId()) && top.kind.equals(page.kind)) {
                current = top;
                active.put(player.getUniqueId(), this);
            }
        }

        private boolean dirty() { return !Arrays.equals(slots, saved) || !title.equals(savedTitle); }

        private void checkpoint() {
            if (undo.size() >= 64) undo.removeLast();
            undo.push(new Undo(slots.clone(), title));
        }

        private void show() {
            if (selected < 0) clearCursor(player);
            var page = page("edit", 54);
            int count = 0;
            for (int i = 0; i < SIZE; i++) {
                if (LegacyHands.locked(kit, i)) continue;
                final int slot = i;
                ItemStack item = original[slots[i]];
                if (!empty(item)) count++;
                if (selected != slot && !empty(item)) page.filledSlots.add(rawSlot(i));
                put(page, rawSlot(i), icon(slot, selected == slot ? null : item), () -> select(slot));
            }
            if (selected < 0) control(page, "info", Map.of(), () -> {});
            else control(page, "cancel", Map.of("position", position(selected)), () -> { selected = -1; show(); });
            control(page, "choose", Map.of("kit", name(kit)), this::choose);
            if (kit.equals("vanilla")) control(page, "free", Map.of(),
                    () -> leave(() -> plugin.freeKit.open(player, () -> open(player, kit, back))));
            plugin.menus.control(page, 45, "return", Map.of(), e -> leave(back));
            if (!undo.isEmpty()) control(page, "undo", Map.of("count", undo.size()), () -> {
                Undo prior = undo.pop();
                slots = prior.slots();
                title = prior.name();
                selected = -1;
                show();
            });
            control(page, "rename", Map.of("name", title, "count", count), this::rename);
            control(page, "reset", Map.of(), this::reset);
            control(page, "save", Map.of("name", title, "state", text(dirty() ? "dirty" : "clean")), () -> {
                save();
                show();
            });
            display(page);
        }

        private ItemStack icon(int slot, ItemStack originalItem) {
            Map<String,?> vars = Map.of("position", position(slot));
            if (empty(originalItem)) {
                return button(slot < 36 ? "positions.storage-empty" :
                        selected < 0 ? "positions.empty" : "positions.target", vars);
            }
            var result = originalItem.clone();
            var meta = result.getItemMeta();
            var lore = new ArrayList<>(Objects.requireNonNullElse(meta.lore(), List.of()));
            String state = selected < 0 ? "select" : "exchange";
            lore.add(plugin.text.render(menu.getString("positions." + state, ""), vars).decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            result.setItemMeta(meta);
            return result;
        }

        private void select(int slot) {
            if (LegacyHands.locked(kit, slot)) return;
            if (selected < 0) {
                if (empty(original[slots[slot]]) || !player.getItemOnCursor().isEmpty()) return;
                // Carry a tagged display copy only. Real inventories never supply or receive Kit items.
                var preview = Studio.icon(plugin, original[slots[slot]], null);
                preview.editMeta(m -> m.getPersistentDataContainer().set(cursorKey, PersistentDataType.BYTE, (byte)1));
                selected = slot;
                show();
                if (player.getOpenInventory().getTopInventory().getHolder() == current && current.kind.equals("layout-edit")) {
                    player.setItemOnCursor(preview);
                } else selected = -1;
                return;
            } else {
                if (!isCursor(player.getItemOnCursor())) { selected = -1; show(); return; }
                if (selected != slot) {
                    int[] next = slots.clone();
                    next[slot] = slots[selected];
                    next[selected] = slots[slot];
                    if (!valid(next, original)) throw new IllegalArgumentException(text("incompatible"));
                    checkpoint();
                    slots = next;
                }
                selected = -1;
            }
            show();
        }

        private void release() {
            selected = -1;
            clearCursor(player);
        }

        private void choose() {
            release();
            var page = page("choose", 54);
            kitChoices(page, player, kit, title, (k, previous) -> {
                if (k.equals(kit)) show();
                else leave(() -> open(player, k, flash(k)||LegacyKits.contains(k)||BedWars.modern(k) ? previous : back));
            }, this::choose);
            plugin.menus.back(page, player, this::show);
            display(page);
        }

        private void save() {
            Menus.require(player, "arena.use");
            if (!valid(slots, original)) throw new IllegalArgumentException(text("invalid"));
            var data = player.getPersistentDataContainer();
            storeOrder(player,kit,slots);
            data.set(dataKey(kit, "name"), PersistentDataType.STRING, title);
            player.saveData();
            saved = slots.clone();
            savedTitle = title;
            release();
            plugin.text.ok(player, plugin.text.fill(text("saved"), Map.of("kit", name(kit))));
        }

        private void rename() {
            release();
            plugin.input.ask(player, text("rename"), value -> {
                if (value.isBlank() || !value.matches("[\\p{L}\\p{N} _·-]{1,20}"))
                    throw new IllegalArgumentException(text("invalid-name"));
                if (!title.equals(value)) {
                    checkpoint();
                    title = value;
                }
                show();
            }, this::show);
        }

        private void reset() {
            release();
            var page = page("reset", 27);
            control(page, "confirm-reset", Map.of(), () -> {
                int[] defaults = LegacyHands.order(kit, original, identity());
                if (!Arrays.equals(slots, defaults)) {
                    checkpoint();
                    slots = defaults;
                }
                show();
            });
            control(page, "continue", Map.of(), this::show);
            display(page);
        }

        private void leave(Runnable after) {
            release();
            if (!dirty()) {
                after.run();
                return;
            }
            var page = page("unsaved", 27);
            control(page, "save-back", Map.of(), () -> { save(); after.run(); });
            control(page, "discard", Map.of(), () -> {
                slots = saved.clone();
                title = savedTitle;
                undo.clear();
                after.run();
            });
            control(page, "continue", Map.of(), this::show);
            display(page);
        }
    }

    private boolean isCursor(ItemStack item) {
        return item != null && item.getType() == Material.PAPER
                && item.getPersistentDataContainer().has(cursorKey, PersistentDataType.BYTE);
    }

    void clearCursor(Player player) {
        if (isCursor(player.getItemOnCursor())) player.setItemOnCursor(null);
    }

    boolean carrying(Player player, Menus.Page page) {
        Editor editor = active.get(player.getUniqueId());
        return editor != null && editor.current == page && editor.selected >= 0;
    }

    boolean editing(Player player) {
        return active.containsKey(player.getUniqueId());
    }

    // Vanilla QUICK_CRAFT gestures must not distribute stacks into the actual inventory.
    // Apply one permutation on the next tick, after the cancelled transaction has rolled back.
    void drag(Player player, Menus.Page page, Set<Integer> rawSlots) {
        Editor editor = active.get(player.getUniqueId());
        if (!carrying(player, page) || page.pending || rawSlots.size() != 1) return;
        int raw = rawSlots.iterator().next();
        int dest = page.layoutSlots.getOrDefault(raw, -1);
        if (dest < 0 || !page.actions.containsKey(raw)) return;
        page.pending = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            page.pending = false;
            if (!player.isOnline() || player.getOpenInventory().getTopInventory().getHolder() != page
                    || !carrying(player, page) || !isCursor(player.getItemOnCursor())) return;
            try { editor.select(dest); plugin.audio.play(player, page.sounds.getOrDefault(raw, "move")); }
            catch (IllegalArgumentException ex) { plugin.text.error(player, ex.getMessage()); }
        });
    }

    @EventHandler
    public void close(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        UUID owner = player.getUniqueId();
        Editor editor = active.get(owner);
        if (editor == null || event.getInventory().getHolder() != editor.current) return;
        editor.release();
        boolean main = editor.current.kind.equals("layout-edit");
        if (event.getReason() != InventoryCloseEvent.Reason.PLAYER || (main && !editor.dirty())) {
            active.remove(owner, editor);
            return;
        }
        // Keep the editor busy until the escape action can reopen its page or discard the session.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!active.remove(owner, editor) || !player.isOnline() || player.isDead() || plugin.input.active(player)) return;
            InventoryType type = player.getOpenInventory().getType();
            if (type != InventoryType.CRAFTING && type != InventoryType.CREATIVE) return;
            Room room = plugin.games.room(player);
            if (room != null && !room.waiting() && !Games.onlyWatching(room, owner)) return;
            if (main) editor.leave(editor.back);
            else editor.show();
        });
    }
}

package cn.qiyuan.arena;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.OminousBottleMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;

/** Exports safe, read-only plugin configuration for the Arena Studio browser. */
final class StudioSync {
    static final String FILE_NAME = "studio-sync.json";
    private static final Object OMIT = new Object();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private final ArenaPlugin plugin;
    private final AtomicLong revision = new AtomicLong();
    private final Object writeLock = new Object();

    StudioSync(ArenaPlugin plugin) {
        this.plugin = plugin;
    }

    void refreshNextTick() {
        Bukkit.getScheduler().runTask(plugin, this::refresh);
    }

    void refresh() {
        if (!Bukkit.isPrimaryThread()) {
            refreshNextTick();
            return;
        }
        if (plugin.files == null || plugin.files.studio == null || plugin.files.kits == null) return;
        final String payload;
        try {
            payload = json(document());
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("Arena Studio 快照生成失败：" + exception.getMessage());
            return;
        }
        long current = revision.incrementAndGet();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(current, payload));
    }

    private Map<String, Object> document() {
        var result = new LinkedHashMap<String, Object>();
        result.put("format", 1);
        result.put("kits", kits());
        result.put("pvp", Map.of("initial", pvpValues(PvpRules.read(plugin.getConfig()))));
        result.put("pages", nativePages());
        var overrides = new LinkedHashMap<String, Object>();
        var pages=section(plugin.files.studio.getConfigurationSection("pages"));
        pages.remove("kit-"+Loadouts.ROGUE);
        pages.keySet().removeIf(Studio::retiredPage);
        overrides.put("pages", pages);
        overrides.put("hud", section(plugin.files.studio.getConfigurationSection("hud")));
        result.put("overrides", overrides);
        return result;
    }

    private List<Map<String, Object>> kits() {
        var ids = new LinkedHashSet<String>(Loadouts.KITS);
        ids.addAll(LegacyKits.ALL);
        FlashRules.LOADOUTS.stream().map(Loadouts::flashKey).forEach(ids::add);
        var configured = plugin.files.kits.getConfigurationSection("kits");
        if (configured != null) ids.addAll(configured.getKeys(false));

        var result = new ArrayList<Map<String, Object>>();
        for (String id : ids) {
            var config = plugin.files.kits.getConfigurationSection((Loadouts.fixedMatch(id)?"mode-kits.":"kits.") + id);
            boolean builtin = Menus.reservedKit(id);
            if (!includeKit(id, builtin, config)) continue;

            ItemStack[] items;
            try {
                items = Loadouts.known(id) ? plugin.loadouts.base(id) : plugin.games.kit(id);
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("Studio 无法读取 Kit " + id + "：" + exception.getMessage());
                // Do not let a broken override turn all of the pit's stock slots into empty
                // Studio slots. A failure to load even the stock template aborts this snapshot,
                // leaving the last good one in place.
                items = Loadouts.PIT.equals(id) ? plugin.games.rawKit(id) : new ItemStack[41];
                if(Loadouts.PIT.equals(id)&&java.util.Arrays.stream(items).allMatch(AdminKitDraft::empty))
                    throw new IllegalArgumentException("卡坑装备模板为空。",exception);
            }

            var entry = new LinkedHashMap<String, Object>();
            entry.put("id", id);
            entry.put("name", builtin ? plugin.loadouts.name(id)
                    : config.getString("display-name", id));
            entry.put("playable", builtin || config.getBoolean("arena-playable", true));
            entry.put("custom", !builtin);

            ItemStack icon = configuredIcon(id);
            if (icon == null) icon = fallbackIcon(id, items);
            if (icon != null) {
                entry.put("material", icon.getType().name());
                entry.put("icon", item(icon));
            }

            var slots = new LinkedHashMap<String, Object>();
            for (int slot = 0; slot < items.length; slot++) {
                ItemStack stack = items[slot];
                if (stack != null && !stack.isEmpty()) slots.put(Integer.toString(slot), item(stack));
            }
            entry.put("slots", slots);
            entry.put("pvp", pvpValues(PvpRules.forMode(id,PvpRules.forKit(plugin, id))));
            result.add(entry);
        }
        return result;
    }

    static boolean includeKit(String id, boolean builtin, ConfigurationSection config) {
        // Studio kit pages edit reusable equipment. Draft growth belongs to the match only.
        return !Loadouts.ROGUE.equals(id) && Menus.selectableAdminKit(id)
                && (builtin || config != null && config.isList("items"));
    }

    private ItemStack configuredIcon(String id) {
        String key = "crystal".equals(id) ? "vanilla" : id;
        ItemStack icon = plugin.files.kits.getItemStack("admin-icons." + key);
        return icon == null || icon.isEmpty() ? null : icon.clone();
    }

    private ItemStack fallbackIcon(String id, ItemStack[] items) {
        String key = "crystal".equals(id) ? "vanilla" : id;
        String path = "arena." + LegacyKits.path(key);
        Material configured = Material.matchMaterial(plugin.files.menus.getString(path + ".material", ""));
        if (configured != null && configured.isItem()) return new ItemStack(configured);
        for (ItemStack stack : items) if (stack != null && !stack.isEmpty()) return stack.clone();
        return null;
    }

    private Map<String, Object> nativePages() {
        var pages=nativePages(plugin.files.menus, plugin.files.studio);
        addModePages(pages,plugin.files.menus,plugin.getConfig(),plugin.text);
        return pages;
    }

    // Export menu previews separately from editable kit templates. The draft selector
    // remains visible in Studio without ever enabling a kit-rogue-draft inventory.
    static void addModePages(Map<String,Object> pages,ConfigurationSection menus,ConfigurationSection config,Text text){
        var draft=menus.getConfigurationSection("arena.kits."+Loadouts.ROGUE);
        var back=menus.getConfigurationSection("buttons.return");
        if(draft!=null&&back!=null)for(String id:List.of("rogue-loadouts","arena-watch-rogue")){
            var slots=new LinkedHashMap<String,Object>();
            var card=nativeItem(draft);
            var lore=new ArrayList<>(List.of("&7"+draft.getString("detail","")));
            if(id.equals("rogue-loadouts"))lore.add(text.fill(menus.getString("arena.queue.rogue-rule",""),
                    Map.of("pool",RogueCards.Pool.FULL.label())));
            else lore.addAll(menus.getStringList("arena.buttons.watch-choose.lore"));
            card.put("lore",lore);
            slots.put(Integer.toString(draft.getInt("slot",13)),card);
            slots.put("22",nativeItem(back));
            pages.put(id,Map.of("size",27,"title",menus.getString("titles."+id,""),"slots",slots));
        }
        var layout=menus.getConfigurationSection("arena.pit-size-slots");
        if(layout==null||back==null)return;
        var size=PitMap.defaults(config);
        for(String id:List.of("arena-pit-size","arena-pit-defaults")){
            var slots=new LinkedHashMap<String,Object>();
            boolean admin=id.equals("arena-pit-defaults");
            for(String field:List.of("info","x","y","z","reset")){
                var button=menus.getConfigurationSection("arena.buttons.pit-"+field);
                if(button==null||!layout.isInt(field))continue;
                var item=nativeItem(button);
                int value=switch(field){case "x"->size.x();case "y"->size.y();default->size.z();};
                var values=Map.of("value",value,"size",admin&&field.equals("reset")?PitMap.defaults(null).label():size.label(),
                        "outer",size.outerLabel(),"scope",menus.getString(admin?"arena.pit-size-global":"arena.pit-size-private",""),
                        "min",config.getInt("kakeng.limits.min-"+field,field.equals("y")?8:16),
                        "max",config.getInt("kakeng.limits.max-"+field,field.equals("y")?192:160));
                item.put("name",text.fill(button.getString("name",""),values));
                item.put("lore",button.getStringList("lore").stream().map(line->text.fill(line,values)).toList());
                slots.put(Integer.toString(layout.getInt(field)),item);
            }
            slots.put(Integer.toString(layout.getInt("back",22)),nativeItem(back));
            pages.put(id,Map.of("size",27,"title",menus.getString("titles."+id,""),"slots",slots));
        }
    }

    static Map<String, Object> nativePages(ConfigurationSection menus, ConfigurationSection studio) {
        var pages = new LinkedHashMap<String, Object>();
        if (menus == null) return pages;

        ConfigurationSection pvpConfig = menus.getConfigurationSection("pvp");
        if (pvpConfig != null) {
            var pvp = new LinkedHashMap<String, Object>();
            pvp.put("size", 54);
            pvp.put("title", studio == null ? "&8本场对决 · PvP 优化"
                    : studio.getString("titles.arena-pvp", "&8本场对决 · PvP 优化"));
            var slots = new LinkedHashMap<String, Object>();
            var ruleSlots = new LinkedHashMap<String, Object>();
            ConfigurationSection fields = pvpConfig.getConfigurationSection("fields");
            if (fields != null) for (String key : PvpMenu.FIELDS) {
                ConfigurationSection field = fields.getConfigurationSection(key);
                if (field == null || !field.isInt("slot")) continue;
                int slot = field.getInt("slot");
                if (slot < 0 || slot >= 54) continue;
                var item = nativeItem(field);
                item.put("field", key);
                if (field.isList("options")) item.put("options", field.getStringList("options"));
                if (PvpMenu.matchRule(key) && pvpConfig.isInt("rule-layout."+key))
                    ruleSlots.put(Integer.toString(pvpConfig.getInt("rule-layout."+key)), item);
                else slots.put(Integer.toString(slot), item);
            }
            pvp.put("slots", slots);
            pages.put("pvp", pvp);
            if(!ruleSlots.isEmpty())pages.put("arena-match-rules",Map.of("size",36,
                    "title",menus.getString("titles.arena-match-rules","&8对局规则"),"slots",ruleSlots));
        }
        return pages;
    }

    static Map<String, Object> nativeItem(ConfigurationSection config) {
        var item = new LinkedHashMap<String, Object>();
        String material = config.getString("material", "");
        if (!material.isBlank()) item.put("model", model(material));
        for (String key : List.of("name", "lore", "options", "sound", "decoration")) {
            if (config.contains(key)) item.put(key, safe(config.get(key)));
        }
        String itemModel = config.getString("itemModel", config.getString("item-model", config.getString("item_model", "")));
        if (!itemModel.isBlank()) item.put("itemModel", itemModel);
        for (String key : List.of("customModelData", "custom-model-data", "custom_model_data")) {
            if (config.contains(key)) {
                item.put("customModelData", safe(config.get(key)));
                break;
            }
        }
        if (config.contains("amount")) item.put("count", config.getInt("amount"));
        else if (config.contains("count")) item.put("count", config.getInt("count"));
        return item;
    }

    static Map<String, Object> pvpValues(PvpRules rules) {
        var values = new LinkedHashMap<String, Object>();
        values.put("crystals", bool(rules.crystals()));
        values.put("positions", bool(rules.positions()));
        values.put("arrows", bool(rules.arrows()));
        values.put("items", bool(rules.items()));
        values.put("momentum", bool(rules.momentum()));
        values.put("crafting", bool(rules.crafting()));
        values.put("placing", bool(rules.placing()));
        values.put("mining", bool(rules.mining()));
        values.put("startFood", rules.startFood());
        values.put("startSaturation", rules.startSaturation());
        values.put("playerDropChance", rules.playerDropChance());
        values.put("dropSpread", bool(rules.vanillaDropSpread()));
        values.put("windWall", rules.windWall().ordinal());
        values.put("legacyBlock", rules.legacy().block()?1:0);
        values.put("legacyMute", rules.legacy().mute()?1:0);
        values.put("legacyRod", rules.legacy().rodDamage());
        for(var field:LegacyKnockback.Field.values())
            values.put("legacyKb."+field.key,field.number(rules.legacy().kb().values().get(field)));
        values.put("kb", rules.kb().mode().ordinal());
        values.put("rewind", rules.rewindMs());
        values.put("totem", rules.totemMs());
        values.put("shields", !rules.shields() ? 0 : rules.shieldMs() > 0 ? 2 : 1);
        values.put("shieldLimit", rules.shieldMs());
        values.put("pearl", (int) Math.round(rules.pearlRadius() * 100.0));
        values.put("wind", (int) Math.round(rules.windRadius() * 100.0));
        values.put("horizontal", rules.kb().horizontal());
        values.put("vertical", rules.kb().vertical());
        values.put("sprint", rules.kb().sprint());
        values.put("air", rules.kb().air());
        values.put("sync", bool(rules.kb().sync()));
        return values;
    }

    private static int bool(boolean value) {
        return value ? 1 : 0;
    }

    static Map<String, Object> item(ItemStack stack) {
        return item(stack, false);
    }

    private static Map<String, Object> item(ItemStack stack, boolean insideBox) {
        var result = new LinkedHashMap<String, Object>();
        result.put("model", stack.getType().getKey().toString());
        result.put("count", stack.getAmount());
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (meta.hasDisplayName()) {
                Component name = meta.displayName();
                if (name != null) result.put("name", LEGACY.serialize(name));
            }
            if (meta.hasLore() && meta.lore() != null)
                result.put("lore", meta.lore().stream().map(LEGACY::serialize).toList());
            if (meta.hasEnchants()) {
                var enchants = new LinkedHashMap<String, Object>();
                meta.getEnchants().forEach((enchantment, level) -> enchants.put(enchantment.getKey().toString(), level));
                result.put("enchantments", enchants);
            }
            if (meta instanceof Damageable damageable && damageable.hasDamage())
                result.put("damage", damageable.getDamage());
            if (meta.isUnbreakable()) result.put("unbreakable", true);
            Boolean glint = meta.hasEnchantmentGlintOverride() ? meta.getEnchantmentGlintOverride() : null;
            if (glint != null) result.put("glint", glint);
            if (meta instanceof PotionMeta potion) potion(result, potion);
            if (meta instanceof FireworkMeta firework && firework.hasPower() && firework.getPower() > 0)
                result.put("flight", firework.getPower());
            if (meta instanceof OminousBottleMeta bottle && bottle.hasAmplifier())
                result.put("omen-level", bottle.getAmplifier() + 1);
            if (meta instanceof LeatherArmorMeta leather && leather.isDyed())
                result.put("leather-color", hex(leather.getColor()));
            if (meta instanceof CrossbowMeta crossbow && crossbow.hasChargedProjectiles())
                charge(result, crossbow.getChargedProjectiles());
        }

        if (stack.hasData(DataComponentTypes.MAX_DAMAGE)) {
            Integer maximum = stack.getData(DataComponentTypes.MAX_DAMAGE);
            if (maximum != null && maximum > 0) {
                int damage = stack.hasData(DataComponentTypes.DAMAGE)
                        ? stack.getDataOrDefault(DataComponentTypes.DAMAGE, 0) : 0;
                result.put("max-durability", maximum);
                result.put("durability", Math.max(0, maximum - damage));
            }
        }
        if (!insideBox && StudioKits.isBox(stack.getType()) && stack.hasData(DataComponentTypes.CONTAINER)) {
            var container = stack.getData(DataComponentTypes.CONTAINER);
            if (container != null) {
                var contents = new LinkedHashMap<String, Object>();
                List<ItemStack> items = container.contents();
                for (int slot = 0; slot < Math.min(27, items.size()); slot++) {
                    ItemStack child = items.get(slot);
                    if (child != null && !child.isEmpty()) contents.put(Integer.toString(slot), item(child, true));
                }
                if (!contents.isEmpty()) result.put("contents", contents);
            }
        }

        if (stack.hasData(DataComponentTypes.ITEM_MODEL)) {
            var itemModel = stack.getData(DataComponentTypes.ITEM_MODEL);
            if (itemModel != null) result.put("itemModel", itemModel.toString());
        }
        var customModel = stack.hasData(DataComponentTypes.CUSTOM_MODEL_DATA)
                ? stack.getData(DataComponentTypes.CUSTOM_MODEL_DATA) : null;
        if (customModel != null) {
            var data = new LinkedHashMap<String, Object>();
            if (!customModel.floats().isEmpty()) data.put("floats", customModel.floats());
            if (!customModel.flags().isEmpty()) data.put("flags", customModel.flags());
            if (!customModel.strings().isEmpty()) data.put("strings", customModel.strings());
            if (!customModel.colors().isEmpty())
                data.put("colors", customModel.colors().stream().map(StudioSync::hex).toList());
            if (!data.isEmpty()) result.put("customModelData", data);
        }
        if (KitItems.POTION_FORMS.contains(stack.getType()) && stack.hasData(DataComponentTypes.MAX_STACK_SIZE)) {
            Integer maximum = stack.getData(DataComponentTypes.MAX_STACK_SIZE);
            if (maximum != null && maximum > 1 && maximum <= 99) result.put("potion-stack", maximum);
        }
        return result;
    }

    static void potion(Map<String, Object> result, PotionMeta meta) {
        if (meta.hasBasePotionType()) {
            var type = meta.getBasePotionType();
            if (type != null) result.put("potion", type.name());
        }
        if (meta.hasColor()) result.put("potion-color", hex(meta.getColor()));
        if (meta.hasCustomEffects()) putEffects(result, "effects", meta.getCustomEffects());
    }

    private static void putEffects(Map<String, Object> result, String key, List<PotionEffect> customEffects) {
        var effects = new ArrayList<Map<String, Object>>();
        for (PotionEffect effect : customEffects) {
            var type = effect.getType().getKey();
            if (!type.getNamespace().equals("minecraft") || !type.getKey().matches("[a-z_]+")) continue;
            var row = new LinkedHashMap<String, Object>();
            row.put("type", type.getKey());
            row.put("level", effect.getAmplifier() + 1);
            row.put("seconds", effect.getType().isInstant() ? 1
                    : Math.max(1, (int) Math.min(Integer.MAX_VALUE, ((long) effect.getDuration() + 19L) / 20L)));
            effects.add(row);
        }
        if (!effects.isEmpty()) result.put(key, effects);
    }

    private static void charge(Map<String, Object> result, List<ItemStack> projectiles) {
        if (projectiles.isEmpty()) return;
        ItemStack projectile = projectiles.getFirst();
        if (projectile == null || projectile.isEmpty()) return;
        String material = switch (projectile.getType()) {
            case ARROW -> "arrow";
            case SPECTRAL_ARROW -> "spectral_arrow";
            case TIPPED_ARROW -> "tipped_arrow";
            case FIREWORK_ROCKET -> "firework_rocket";
            default -> null;
        };
        if (material == null) return;
        var charge = new LinkedHashMap<String, Object>();
        charge.put("material", material);
        if (projectile.getItemMeta() instanceof PotionMeta potion && material.equals("tipped_arrow")) {
            if (potion.hasBasePotionType() && potion.getBasePotionType() != null)
                charge.put("potion", potion.getBasePotionType().name());
            if (potion.hasCustomEffects()) putEffects(charge, "effects", potion.getCustomEffects());
        } else if (projectile.getItemMeta() instanceof FireworkMeta firework && firework.hasPower()
                && firework.getPower() > 0) charge.put("flight", firework.getPower());
        result.put("charge", charge);
    }

    private static String hex(Color color) {
        return String.format(Locale.ROOT, "#%06X", color.asRGB() & 0xFFFFFF);
    }

    private static String model(String material) {
        String value = material.trim().toLowerCase(Locale.ROOT);
        return value.contains(":") ? value : "minecraft:" + value;
    }

    private static Map<String, Object> section(ConfigurationSection section) {
        if (section == null) return new LinkedHashMap<>();
        var result = new LinkedHashMap<String, Object>();
        section.getValues(false).forEach((key, value) -> {
            Object converted = safe(value);
            if (converted != OMIT) result.put(key, converted);
        });
        return result;
    }

    private static Object safe(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Integer
                || value instanceof Long || value instanceof Short || value instanceof Byte) return value;
        if (value instanceof Number number) return Double.isFinite(number.doubleValue()) ? value : OMIT;
        if (value instanceof ConfigurationSection section) return section(section);
        if (value instanceof ItemStack stack) return stack.isEmpty() ? OMIT : item(stack);
        if (value instanceof NamespacedKey key) return key.toString();
        if (value instanceof net.kyori.adventure.key.Key key) return key.toString();
        if (value instanceof Enum<?> enumeration) return enumeration.name();
        if (value instanceof Map<?, ?> map) {
            var result = new LinkedHashMap<String, Object>();
            map.forEach((key, nested) -> {
                if (!(key instanceof String text)) return;
                Object converted = safe(nested);
                if (converted != OMIT) result.put(text, converted);
            });
            return result;
        }
        if (value instanceof Iterable<?> iterable) {
            var result = new ArrayList<Object>();
            for (Object element : iterable) {
                Object converted = safe(element);
                result.add(converted == OMIT ? null : converted);
            }
            return result;
        }
        if (value.getClass().isArray()) {
            var result = new ArrayList<Object>();
            int length = java.lang.reflect.Array.getLength(value);
            for (int index = 0; index < length; index++) {
                Object converted = safe(java.lang.reflect.Array.get(value, index));
                result.add(converted == OMIT ? null : converted);
            }
            return result;
        }
        return OMIT;
    }

    static String json(Object value) {
        var output = new StringBuilder(32_768);
        appendJson(output, value);
        return output.toString();
    }

    private static void appendJson(StringBuilder output, Object value) {
        if (value == null) {
            output.append("null");
        } else if (value instanceof String text) {
            appendString(output, text);
        } else if (value instanceof Boolean) {
            output.append(value);
        } else if (value instanceof Number number) {
            if (!Double.isFinite(number.doubleValue())) output.append("null");
            else output.append(number);
        } else if (value instanceof Map<?, ?> map) {
            output.append('{');
            boolean first = true;
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key))
                    throw new IllegalArgumentException("JSON 对象的键必须是字符串。");
                if (!first) output.append(',');
                first = false;
                appendString(output, key);
                output.append(':');
                appendJson(output, entry.getValue());
            }
            output.append('}');
        } else if (value instanceof Iterable<?> iterable) {
            output.append('[');
            boolean first = true;
            for (Object element : iterable) {
                if (!first) output.append(',');
                first = false;
                appendJson(output, element);
            }
            output.append(']');
        } else if (value.getClass().isArray()) {
            output.append('[');
            int length = java.lang.reflect.Array.getLength(value);
            for (int index = 0; index < length; index++) {
                if (index > 0) output.append(',');
                appendJson(output, java.lang.reflect.Array.get(value, index));
            }
            output.append(']');
        } else {
            throw new IllegalArgumentException("不支持的 JSON 值类型：" + value.getClass().getName());
        }
    }

    private static void appendString(StringBuilder output, String value) {
        output.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> output.append("\\\"");
                case '\\' -> output.append("\\\\");
                case '\b' -> output.append("\\b");
                case '\f' -> output.append("\\f");
                case '\n' -> output.append("\\n");
                case '\r' -> output.append("\\r");
                case '\t' -> output.append("\\t");
                default -> {
                    if (character < 0x20) output.append(String.format(Locale.ROOT, "\\u%04x", (int) character));
                    else output.append(character);
                }
            }
        }
        output.append('"');
    }

    private void write(long current, String payload) {
        synchronized (writeLock) {
            if (revision.get() != current) return;
            Path target = plugin.getDataFolder().toPath().resolve(FILE_NAME);
            Path temporary = null;
            try {
                Files.createDirectories(target.getParent());
                temporary = Files.createTempFile(target.getParent(), FILE_NAME, ".tmp");
                Files.writeString(temporary, payload, StandardCharsets.UTF_8);
                if (revision.get() != current) return;
                try {
                    Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException exception) {
                plugin.getLogger().warning("Arena Studio 快照写入失败：" + exception.getMessage());
            } finally {
                if (temporary != null) {
                    try {
                        Files.deleteIfExists(temporary);
                    } catch (IOException exception) {
                        plugin.getLogger().fine("无法清理 Arena Studio 临时快照：" + exception.getMessage());
                    }
                }
            }
        }
    }
}

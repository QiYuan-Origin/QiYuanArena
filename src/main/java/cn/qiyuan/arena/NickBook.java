package cn.qiyuan.arena;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.YamlConfiguration;

/** Entries without an id are reservations for uncached logins, never guessed offline UUIDs. */
record NickBook(List<Entry> entries) {
    record Entry(UUID id, String account, String alias) {}
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{Nd}_]{1,16}");
    static final NickBook EMPTY = new NickBook(List.of());

    NickBook {
        entries = List.copyOf(entries);
        var owners = new HashSet<Object>();
        var aliases = new HashSet<String>();
        for (Entry entry : entries) {
            if (!valid(entry.account()) || !valid(entry.alias())
                    || !owners.add(entry.id() == null ? key(entry.account()) : entry.id())
                    || !aliases.add(key(entry.alias()))) throw new IllegalArgumentException("Invalid or duplicate nickname record");
        }
    }

    static boolean valid(String name) {
        return name != null && name.length() <= 16 && NAME.matcher(name).matches();
    }

    static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    Entry lookup(UUID id, String account) {
        Entry pending = null;
        for (Entry entry : entries) {
            if (id != null && id.equals(entry.id())) return entry;
            if (entry.account().equalsIgnoreCase(account) && (id == null || entry.id() == null)) pending = entry;
        }
        return pending;
    }

    boolean reserved(String alias, Entry except) {
        return entries.stream().anyMatch(e -> !e.equals(except) && e.alias().equalsIgnoreCase(alias));
    }

    NickBook edit(UUID id, String account, String alias) {
        Entry old = lookup(id, account);
        var next = new ArrayList<>(entries);
        next.remove(old);
        if (alias != null) next.add(new Entry(id == null && old != null ? old.id() : id, account, alias));
        return new NickBook(next);
    }

    NickBook bind(UUID id, String account) {
        Entry current = lookup(Objects.requireNonNull(id), account);
        if (current == null || id.equals(current.id()) && account.equals(current.account())) return this;
        return edit(id, account, current.alias());
    }

    // Never let a reservation shadow an actual login. Re-evaluate when that player leaves.
    Map<UUID, Entry> visible(Map<String, UUID> online) {
        var active = new HashMap<UUID, Entry>();
        for (Entry entry : entries) {
            UUID owner = online.get(key(entry.alias()));
            if (entry.id() != null && (owner == null || owner.equals(entry.id()))) active.put(entry.id(), entry);
        }
        return Map.copyOf(active);
    }

    YamlConfiguration save() {
        var data = new YamlConfiguration();
        data.set("format", 1);
        data.set("players", entries.stream().map(entry -> Map.of("uuid", Objects.toString(entry.id(), ""),
                "account", entry.account(), "alias", entry.alias())).toList());
        return data;
    }

    static NickBook load(YamlConfiguration data) {
        if (data.getInt("format") != 1 || !data.isList("players"))
            throw new IllegalArgumentException("Unknown nickname data format");
        var records = new ArrayList<Entry>();
        for (Object row : Objects.requireNonNull(data.getList("players"))) {
            if (!(row instanceof Map<?, ?> map) || !(map.get("uuid") instanceof String raw)
                    || !(map.get("account") instanceof String account) || !(map.get("alias") instanceof String alias))
                throw new IllegalArgumentException("Invalid nickname data");
            records.add(new Entry(raw.isEmpty() ? null : UUID.fromString(raw), account, alias));
        }
        return new NickBook(records);
    }
}

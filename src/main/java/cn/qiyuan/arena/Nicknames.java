package cn.qiyuan.arena;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Display identities only. The account, UUID, signed chat and Arena data always belong to the login. */
final class Nicknames implements Listener {
    private static final String DATA = "nicknames.yml";
    private final ArenaPlugin plugin;
    private final NickPackets packets;
    private final File file;
    private NickBook book;
    private final Map<UUID, Original> original = new HashMap<>();
    private final Map<UUID, String> resolving = new HashMap<>();
    private boolean closed;

    private record Original(Component display, Component tab) {}
    private record View(Map<UUID, NickBook.Entry> aliases, Map<String, String> entries,
                        Map<UUID, ProfileProperty> skins) {
        static final View EMPTY = new View(Map.of(), Map.of(), Map.of());
    }
    // Shared by static formatting helpers, chat renderers, status pings and outbound packet handlers.
    // Immutable snapshots contain no server objects or mutable plugin state.
    private static volatile View view = View.EMPTY;

    Nicknames(ArenaPlugin plugin) {
        this.plugin = plugin;
        this.packets = new NickPackets(plugin);
        this.file = new File(plugin.getDataFolder(), DATA);
        this.book = file.isFile() ? NickBook.load(plugin.files.read(DATA)) : NickBook.EMPTY;
    }

    static String name(OfflinePlayer player) {
        return name(player.getUniqueId(), player.getName());
    }

    static String name(UUID id) {
        String alias = name(id, null);
        if (alias != null || id == null || Bukkit.getServer() == null) return alias;
        Player player = Bukkit.getPlayer(id);
        return player == null ? Bukkit.getOfflinePlayer(id).getName() : player.getName();
    }

    static String name(UUID id, String fallback) {
        var entry = id == null ? null : view.aliases().get(id);
        return entry == null ? fallback : entry.alias();
    }

    String alias(UUID id) { return name(id, null); }
    String replaceEntry(String realName) { return view.entries().getOrDefault(realName, realName); }
    ProfileProperty texture(UUID id) { return view.skins().get(id); }

    static Player find(String shown) {
        if (shown == null || shown.isBlank()) return null;
        Player player = Bukkit.getPlayerExact(shown);
        if (player != null && shown.equalsIgnoreCase(name(player))) return player;
        for (NickBook.Entry entry : view.aliases().values()) {
            if (entry.alias().equalsIgnoreCase(shown)) return Bukkit.getPlayer(entry.id());
        }
        return null;
    }

    static PlayerProfile profile(Player player) {
        PlayerProfile shown = aliasProfile(player.getUniqueId());
        return shown == null ? player.getPlayerProfile() : shown;
    }

    static PlayerProfile aliasProfile(UUID id) {
        View current = view;
        var entry = current.aliases().get(id);
        if (entry == null) return null;
        PlayerProfile profile = Bukkit.createProfileExact(id, entry.alias());
        var texture = current.skins().get(id);
        if (texture != null) profile.setProperty(texture);
        return profile;
    }

    void start() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            bind(player);
            packets.install(player);
        }
        publish(null);
    }

    private void save(NickBook next) {
        FilesConfig.atomic(file, next.save());
        book = next;
    }

    private void bind(Player player) {
        NickBook next = book.bind(player.getUniqueId(), player.getName());
        if (next == book) return;
        try {
            save(next);
        } catch (IllegalStateException failure) {
            // Keep the original reservation on disk. Do not break the player's join flow.
            book = next;
            plugin.getLogger().log(Level.SEVERE, "无法保存竞技场昵称绑定", failure);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        bind(player);
        publish(player);
        packets.install(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void joinText(PlayerJoinEvent event) {
        var player = event.getPlayer();
        var line = event.joinMessage();
        if (alias(player.getUniqueId()) != null && line instanceof TranslatableComponent join
                && join.key().equals("multiplayer.player.joined.renamed")) {
            // Vanilla can append the previous account name as a second translation argument.
            line = Component.translatable("multiplayer.player.joined", Component.text(name(player))).style(join.style());
        }
        event.joinMessage(mask(line, player));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void quitText(PlayerQuitEvent event) {
        event.quitMessage(mask(event.quitMessage(), event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void deathText(PlayerDeathEvent event) {
        Component line = mask(event.deathMessage(), event.getEntity());
        Player killer = event.getDamageSource().getCausingEntity() instanceof Player p ? p : event.getEntity().getKiller();
        if (killer != null) line = mask(line, killer);
        event.deathMessage(line);
    }

    private static Component mask(Component line, Player player) {
        return substitute(line, player.getName(), name(player));
    }

    static Component substitute(Component line, String old, String shown) {
        if (line == null || old.equals(shown)) return line;
        Pattern word = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(old) + "(?![A-Za-z0-9_])");
        Component updated = line.replaceText(builder -> builder.match(word).replacement((match, text) -> text.content(shown)));
        return metadata(updated, old, shown);
    }

    // Vanilla identity components include an insertion string, a hover name and a /tell suggestion.
    // Do not redirect a private message to an unrelated account whose real name happens to be the alias.
    private static Component metadata(Component line, String old, String shown) {
        if (line instanceof TranslatableComponent translated && !translated.arguments().isEmpty()) {
            line = translated.arguments(translated.arguments().stream()
                    .map(argument -> argument.value() instanceof Component value ? metadata(value, old, shown) : argument)
                    .toList());
        }
        if (!line.children().isEmpty())
            line = line.children(line.children().stream().map(c -> metadata(c, old, shown)).toList());
        if (old.equals(line.insertion())) line = line.insertion(shown);
        var hover = line.hoverEvent();
        if (hover != null && hover.value() instanceof HoverEvent.ShowEntity entity && entity.name() != null) {
            if (net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(entity.name()).equals(old))
                line = line.hoverEvent(HoverEvent.showEntity(entity.name(Component.text(shown))));
        }
        var click = line.clickEvent();
        if (click != null && click.action() == ClickEvent.Action.SUGGEST_COMMAND
                && click.payload() instanceof ClickEvent.Payload.Text value
                && value.value().strip().equalsIgnoreCase("/tell " + old)) line = line.clickEvent(null);
        return line;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void ping(PaperServerListPingEvent event) {
        View current = view;
        if (current.aliases().isEmpty() || event.shouldHidePlayers()) return;
        event.getListedPlayers().replaceAll(info -> {
            var entry = info.id() == null ? null : current.aliases().get(info.id());
            return entry == null ? info : new PaperServerListPingEvent.ListedPlayerInfo(entry.alias(), info.id());
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        packets.remove(player);
        original.remove(player.getUniqueId());
        resolving.remove(player.getUniqueId());
        if (!closed && !book.entries().isEmpty()) Bukkit.getScheduler().runTask(plugin, () -> publish(null));
    }

    private void publish(Player joining) {
        if (closed) return;
        var accounts = new HashMap<String, UUID>();
        var online = new HashMap<UUID, Player>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            accounts.put(NickBook.key(player.getName()), player.getUniqueId());
            online.put(player.getUniqueId(), player);
        }
        if (joining != null) {
            accounts.put(NickBook.key(joining.getName()), joining.getUniqueId());
            online.put(joining.getUniqueId(), joining);
        }
        View before = view;
        var aliases = book.visible(accounts);
        var entries = new HashMap<String, String>();
        var skins = new HashMap<UUID, ProfileProperty>();
        aliases.forEach((id, entry) -> {
            Player live = online.get(id);
            if (live != null) entries.put(live.getName(), entry.alias());
            if (entry.equals(before.aliases().get(id)) && before.skins().containsKey(id))
                skins.put(id, before.skins().get(id));
        });
        view = new View(aliases, Map.copyOf(entries), Map.copyOf(skins));
        online.forEach((id, player) -> {
            var previous = before.aliases().get(id);
            var next = aliases.get(id);
            if (Objects.equals(previous, next) && !(next != null && (player == joining || !original.containsKey(id)))) return;
            resolving.remove(id);
            String oldName = previous == null ? player.getName() : previous.alias();
            if (next != null) {
                original.computeIfAbsent(id, ignored -> {
                    var tab = ((CraftPlayer) player).getHandle().getTabListDisplayName();
                    return new Original(player.displayName(), tab == null ? null : player.playerListName());
                });
                player.displayName(Component.text(next.alias()));
                player.playerListName(Component.text(next.alias()));
            } else restore(player);
            if (player != joining) refresh(player, oldName);
            if (next != null) {
                resolving.put(id, next.alias());
                // A new player has not yet received PlayerInfo when the join event runs.
                if (player == joining) Bukkit.getScheduler().runTask(plugin, () -> resolve(player, next.alias(), 0));
                else resolve(player, next.alias(), 0);
            }
        });
        var changed = new java.util.HashSet<>(before.aliases().keySet());
        changed.addAll(aliases.keySet());
        for (UUID id : changed) {
            if (online.containsKey(id)) continue;
            var old = before.aliases().get(id);
            var next = aliases.get(id);
            if (Objects.equals(old, next)) continue;
            String account = next == null ? old.account() : next.account();
            String previous = old == null ? account : old.alias();
            String current = next == null ? account : next.alias();
            PlayerProfile profile = next == null ? Bukkit.createProfileExact(id, account) : aliasProfile(id);
            refreshViews(id, previous, current, profile);
        }
    }

    private void restore(Player player) {
        Original previous = original.remove(player.getUniqueId());
        if (previous == null) return;
        player.displayName(previous.display());
        player.playerListName(previous.tab());
    }

    private void refresh(Player player, String previous) {
        UUID id = player.getUniqueId();
        refreshViews(id, previous, name(player), profile(player));
        plugin.tabList.invalidate(id);
        packets.refresh(player);
    }

    private void refreshViews(UUID id, String previous, String shown, PlayerProfile profile) {
        plugin.menus.renameOpenHeads(id, previous, shown, profile);
        for (Room room : plugin.games.rooms.values()) RoundBriefing.rename(room, id, shown, profile);
    }

    // Reuse the existing signed-skin cache. SR may serve the offline account; a name-only
    // fallback is necessary on offline-mode servers whose UUIDs differ from Mojang's.
    private void resolve(Player player, String alias, int attempt) {
        UUID id = player.getUniqueId();
        if (closed || !player.isOnline() || !alias.equals(resolving.get(id)) || !alias.equals(alias(id))) return;
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(alias);
        PlayerSkin.Result result = plugin.playerHeads.signedSkin(cached == null ? null : cached.getUniqueId(), alias);
        if (result.property() == null && cached != null && !result.pending())
            result = plugin.playerHeads.signedSkin(null, alias);
        ProfileProperty skin = result.property();
        if (skin != null) {
            View current = view;
            if (!skin.equals(current.skins().get(id))) {
                var skins = new HashMap<>(current.skins());
                skins.put(id, skin);
                view = new View(current.aliases(), current.entries(), Map.copyOf(skins));
                refresh(player, alias);
            }
        }
        if (attempt < 80 && (result.pending() || skin == null && attempt < 3)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> resolve(player, alias, attempt + 1), attempt == 0 ? 2L : 10L);
        } else resolving.remove(id, alias);
    }

    void command(CommandSender sender, String[] args) {
        if (!sender.hasPermission("arena.nick")) { plugin.text.send(sender, "no-permission"); return; }
        if (args.length != 2 && !(args.length == 1 && sender instanceof Player)) {
            plugin.text.send(sender, "nick-usage"); return;
        }
        String account = args.length == 1 ? sender.getName() : args[0];
        String desired = args[args.length - 1];
        if (!NickBook.valid(account) || !NickBook.valid(desired)) { plugin.text.send(sender, "nick-invalid"); return; }
        Player player = Bukkit.getPlayerExact(account);
        OfflinePlayer cached = player == null ? Bukkit.getOfflinePlayerIfCached(account) : player;
        UUID id = cached == null ? null : cached.getUniqueId();
        if (cached != null && cached.getName() != null) account = cached.getName();
        var old = book.lookup(id, account);
        boolean reset = desired.equalsIgnoreCase("reset") || account.equalsIgnoreCase(desired);
        if (reset && old == null) { plugin.text.send(sender, "nick-none", Map.of("player", account)); return; }
        if (!reset && (book.reserved(desired, old) || Bukkit.getPlayerExact(desired) != null)) {
            plugin.text.send(sender, "nick-taken", Map.of("nick", desired)); return;
        }
        try {
            save(book.edit(id, account, reset ? null : desired));
        } catch (IllegalStateException failure) {
            plugin.getLogger().log(Level.SEVERE, "无法保存竞技场昵称", failure);
            plugin.text.send(sender, "nick-failed"); return;
        }
        publish(null);
        plugin.text.send(sender, reset ? "nick-reset" : player == null ? "nick-offline" : "nick-set",
                Map.of("player", account, "nick", desired));
    }

    List<String> suggest(CommandSender sender, String[] args) {
        if (!sender.hasPermission("arena.nick") || args.length == 0 || args.length > 2) return List.of();
        var candidates = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (args.length == 1) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (!(sender instanceof Player viewer) || viewer.canSee(player))
                    candidates.add(player.getName());
            }
            for (var entry : book.entries()) candidates.add(entry.account());
        }
        if (args.length == 2 || sender instanceof Player) candidates.add("reset");
        String prefix = NickBook.key(args[args.length - 1]);
        return candidates.stream().filter(s -> NickBook.key(s).startsWith(prefix)).toList();
    }

    void close() {
        closed = true;
        resolving.clear();
        view = View.EMPTY;
        for (UUID id : List.copyOf(original.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            restore(player);
            packets.refresh(player);
        }
        original.clear();
        packets.close();
    }
}

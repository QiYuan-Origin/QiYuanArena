package cn.qiyuan.arena;

import java.io.File;
import java.util.Objects;
import java.util.function.ToIntFunction;
import javax.imageio.ImageIO;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.util.CachedServerIcon;

/** Publish both lines and the icon together. The network thread only reads this snapshot. */
final class ArenaServerList implements Listener {
    private record Entry(Component motd, CachedServerIcon icon) {}
    private final ArenaPlugin plugin;
    private volatile Entry entry;

    ArenaServerList(ArenaPlugin plugin) {
        this.plugin=plugin;
        reload();
    }
    void reload() {
        var config=plugin.getConfig();
        if(!config.getBoolean("lobby.standalone") || !config.getBoolean("server-list.enabled")) {
            entry=null;
            return;
        }
        var options=Objects.requireNonNull(config.getConfigurationSection("server-list"));
        CachedServerIcon icon=null;
        if(options.getBoolean("icon")) {
            try {
                var file=new File("server-icon.png");
                if(file.isFile())icon=plugin.getServer().loadServerIcon(file);
                else try(var in=Objects.requireNonNull(plugin.getResource("server-icon.png"))) {
                    icon=plugin.getServer().loadServerIcon(ImageIO.read(in));
                }
            } catch(Exception e) {
                plugin.getLogger().warning("服务器列表图标加载失败，沿用服务器图标。"+e.getMessage());
            }
        }
        entry=new Entry(render(options,plugin.text,plugin.hud::width),icon);
    }
    static Component render(ConfigurationSection options,Text text,ToIntFunction<Component> width) {
        boolean center=options.getBoolean("center");
        var top=line(options.getString("title",""),center,text,width);
        var bottom=line(options.getString("subtitle",""),center,text,width);
        return Component.empty().append(top).appendNewline().append(bottom);
    }
    private static Component line(String raw,boolean center,Text text,ToIntFunction<Component> width) {
        Component parsed=text.parse(raw.replaceAll("\\R"," "));
        if(!center)return parsed;
        // The default list gives the description about 250 GUI pixels after the thumbnail.
        int pixels=width.applyAsInt(parsed)+boldAdvance(parsed,false);
        int spaces=Math.max(0,Math.round((250-pixels)/8f));
        return Component.text(" ".repeat(spaces)).append(parsed);
    }
    private static int boldAdvance(Component part,boolean inherited) {
        boolean bold=switch(part.decoration(TextDecoration.BOLD)) {
            case NOT_SET -> inherited;
            case TRUE -> true;
            case FALSE -> false;
        };
        int extra=bold && part instanceof TextComponent text?(int)text.content().codePoints().count():0;
        for(Component child:part.children())extra+=boldAdvance(child,bold);
        return extra;
    }
    @EventHandler(ignoreCancelled=true)
    public void ping(ServerListPingEvent event) {
        Entry current=entry;
        if(current==null)return;
        event.motd(current.motd());
        if(current.icon()!=null)event.setServerIcon(current.icon());
    }
}

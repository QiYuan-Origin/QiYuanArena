package cn.qiyuan.arena;

import io.papermc.paper.chat.ChatRenderer;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

final class Text {
    private final ArenaPlugin plugin;
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacyAmpersand();
    private static final Pattern LEGACY_COLOR_CODE=Pattern.compile("(?i)&[0-9a-fk-or]");
    private final PermissionNoticeGate permissionNotices=new PermissionNoticeGate();
    Text(ArenaPlugin plugin) { this.plugin = plugin; if(plugin!=null)reloadChat(); }
    private static final java.util.regex.Pattern MASK_COLOR=java.util.regex.Pattern.compile("(?i)&k((?:&[lmno])*)(&[0-9a-f])");
    private static final java.util.regex.Pattern HINT=java.util.regex.Pattern.compile(
            "(?i)左键|右键|中键|滚轮|双击|拖动|拖拽|蹲下|潜行|红队|蓝队|(?<![a-z0-9_])(?:shift|ctrl|esc|enter|cancel)(?![a-z0-9_])");
    Component parse(String value) {
        if(value==null||value.isEmpty())return Component.empty();
        String raw=value.replace('§','&');
        if(raw.contains("&k")||raw.contains("&K"))raw=MASK_COLOR.matcher(raw).replaceAll("$2&k$1");
        Component parsed=legacy.deserialize(raw);
        if(!HINT.matcher(raw).find()&&!raw.contains("&"))return parsed;
        return parsed.replaceText(b->b.match(HINT).replacement((match,builder)->builder.color(
                switch(match.group()){
                    case "左键","右键" -> net.kyori.adventure.text.format.NamedTextColor.DARK_GREEN;
                    case "红队" -> net.kyori.adventure.text.format.NamedTextColor.RED;
                    case "蓝队" -> net.kyori.adventure.text.format.NamedTextColor.BLUE;
                    default -> net.kyori.adventure.text.format.NamedTextColor.DARK_GREEN;
                })));
    }
    String fill(String source, Map<String, ?> values) {
        String result = localize(source);
        for (var entry : values.entrySet()) result = result.replace("{" + entry.getKey() + "}", localize(String.valueOf(entry.getValue())));
        return result;
    }
    String localize(String source){
        if(plugin==null)return source;
        var section=plugin.files.messages.getConfigurationSection("phrases");if(section==null)return source;
        for(String key:section.getKeys(false)){
            String original=section.getString(key+".source","");
            if(original.equals(source))return section.getString(key+".text",source);
        }
        return source;
    }
    Component render(String source, Map<String, ?> values) { return parse(fill(source, values)); }
    // Only immutable Adventure components cross the async chat boundary. No room, mutable
    // configuration or player-profile lookup is performed by the renderer.
    private record ChatFormat(Component template,boolean standalone) {}
    private volatile ChatFormat chatFormat;
    private final Map<UUID,Integer> chatTeams=new ConcurrentHashMap<>();
    void reloadChat(){
        reloadChat(message("player-chat"),plugin.getConfig().getBoolean("lobby.standalone",false));
    }
    void reloadChat(String template,boolean standalone){chatFormat=new ChatFormat(parse(template),standalone);}
    static Component teamName(String name,int team){
        var color=Objects.requireNonNull(LegacyComponentSerializer.parseChar(Room.color(team).charAt(1))).color();
        return Component.text(name,color);
    }
    void chatTeam(UUID id,String name,int team){chatTeams.put(id,team);}
    void clearChatTeam(UUID id){chatTeams.remove(id);}
    ChatRenderer chat(UUID id,String name){
        ChatFormat format=chatFormat;
        Integer team=chatTeams.get(id);
        Component colored=team==null?null:teamName(name,team);
        if(colored==null&&!format.standalone)return null;
        Component username=colored!=null?colored:Component.text(name);
        return ChatRenderer.viewerUnaware((source,display,message)->chat(format.template,username,message));
    }
    // Replace components in one pass so user text is never interpreted as formatting or another token.
    static Component chat(Component template,Component name,Component message) {
        return template.replaceText(b->b.match("\\{(player|message)\\}")
                .replacement((result,builder)->result.group(1).equals("player")?name:message));
    }
    String message(String key) {
        String value = plugin.files.messages.getString(key);
        if (value == null) throw new IllegalArgumentException("Missing message key: " + key);
        return value;
    }
    void send(CommandSender sender, String key) { send(sender, key, Map.of()); }
    void send(CommandSender sender, String key, Map<String, ?> values) {
        if(key.equals("no-permission")&&!allowPermissionNotice(sender))return;
        sender.sendMessage(formatted(sender,key,values));
    }
    Component formatted(CommandSender sender, String key, Map<String, ?> values) {
        String content = fill(message(key), values);
        if (sender instanceof Player player && plugin.papi != null) content = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, content);
        return parse(plugin.getConfig().getString("prefix", "") + content);
    }
    void error(CommandSender sender, String reason) {
        String value=reason==null?"操作未成功。":reason.startsWith("For input string:")?"请输入有效整数。":reason;
        if(isPermissionNotice(value)&&!allowPermissionNotice(sender))return;
        send(sender,"error",Map.of("reason",value));
        if(sender instanceof Player p)plugin.audio.play(p,"error");
    }
    void ok(CommandSender sender, String value) { send(sender, "success", Map.of("value", value)); }

    private boolean isPermissionNotice(String reason){
        String plain=LEGACY_COLOR_CODE.matcher(reason).replaceAll("");
        String configured=LEGACY_COLOR_CODE.matcher(message("no-permission")).replaceAll("");
        return plain.equals(configured);
    }

    private boolean allowPermissionNotice(CommandSender sender){
        if(!(sender instanceof Player player))return true;
        return permissionNotices.allow(player.getUniqueId(),System.nanoTime());
    }
}

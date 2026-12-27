package cn.qiyuan.arena;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** A custom font scoped to one lore line. Read the shipped provider table once, never on hover. */
final class MapPreviews {
    // 70 px bitmap at ascent 4: 3 px down, with 7 px clear before the next line.
    private static final int PREVIEW_ROWS=8;
    private static final Key FONT=Key.key("arena:maps");
    private static final Map<String, Component> IMAGES=readFont();
    private MapPreviews() {}

    private static Map<String,Component> readFont(){
        var result=new HashMap<String,Component>();
        try(var input=Objects.requireNonNull(MapPreviews.class.getResourceAsStream("/hud-pack/assets/arena/font/maps.json"));
            var reader=new InputStreamReader(input,StandardCharsets.UTF_8)){
            for(var value:JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("providers")){
                var entry=value.getAsJsonObject();
                if(!entry.get("type").getAsString().equals("bitmap"))continue;
                String path=entry.get("file").getAsString();
                String id=path.substring(path.lastIndexOf('/')+1,path.length()-4);
                // Six 21-pixel advances fit even with the client's wide-glyph filter.
                // The custom -1 space cancels Minecraft's automatic gap between glyphs.
                String glyphs=String.join("\ue000",entry.getAsJsonArray("chars").get(0).getAsString().split(""));
                result.put(id,Component.text(glyphs,NamedTextColor.WHITE).font(FONT)
                    .decoration(TextDecoration.ITALIC,false).decoration(TextDecoration.BOLD,false).shadowColor(ShadowColor.none()));
            }
        }catch(IOException e){throw new IllegalStateException("地图预览字体读取失败",e);}
        return Map.copyOf(result);
    }

    record Entry(String id,List<Component> text){
        List<Component> lines(boolean loaded){
            Component image=IMAGES.get(id);
            if(!loaded||image==null)return text;
            var lines=new ArrayList<Component>(text.size()+PREVIEW_ROWS);
            lines.add(image);
            // A tooltip has fixed 10 px line spacing, regardless of bitmap height.
            for(int i=1;i<PREVIEW_ROWS;i++)lines.add(Component.empty());
            lines.addAll(text);
            return lines;
        }
    }

    static void decorate(Menus.Page page,int physical,String id,ItemStack paper,boolean loaded){
        if(id==null||!IMAGES.containsKey(id))return;
        var entry=new Entry(id,List.copyOf(Objects.requireNonNullElse(paper.lore(),List.of())));
        page.previews.put(physical,entry);
        if(loaded)paper.lore(entry.lines(true));
    }

    static void refresh(Player player,boolean loaded){
        if(!(player.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Page page)
                ||!page.owner.equals(player.getUniqueId()))return;
        page.previews.forEach((slot,entry)->{
            var item=page.inventory.getItem(slot);
            if(item!=null){item.lore(entry.lines(loaded));page.inventory.setItem(slot,item);}
        });
    }
}

package cn.qiyuan.arena;

import java.util.List;
import java.util.Locale;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.object.SpriteObjectContents;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BedWarsQueueSpritesTest {
    @Test void legacyMenuIconsHaveDistinctVanillaQueueSprites() throws Exception {
        var menus=ConfigTest.resource("menus/main.yml");
        for(String kit:List.of(BedWars.KIT,BedWars.ITEMS)){
            boolean normal=BedWars.KIT.equals(kit);
            var path="arena."+LegacyKits.path(kit);
            var model=Key.key(menus.getString(path+".material").toLowerCase(Locale.ROOT));
            assertEquals(normal?"red_bed":"fire_charge",model.value());
            assertEquals(!normal,QueueSprites.hasItemTexture(model));
            assertTrue(QueueSprites.supported(model));
            var name=Component.text(menus.getString(path+".name"));
            var label=(ObjectComponent)MatchFlow.queueLabel(model,name);
            var sprite=(SpriteObjectContents)label.contents();
            assertEquals(Key.key(normal?"blocks":"items"),sprite.atlas());
            assertEquals(Key.key(normal?"block/red_wool":"item/fire_charge"),sprite.sprite());
            assertEquals(List.of(Component.space(),name),label.children());
        }
        assertFalse(QueueSprites.supported(Key.key("custom:red_bed")));
        assertEquals(Key.key("item/paper"),QueueSprites.sprite(Key.key("custom:red_bed")).sprite());
    }

    @Test void matchingBarKeepsBothBedWarsNamesInTicketOrder() throws Exception {
        var menus=ConfigTest.resource("menus/main.yml");
        var text=new Text(null);
        var template=text.parse(ConfigTest.resource("messages.yml").getString("queue-active"));
        var labels=List.of(BedWars.KIT,BedWars.ITEMS).stream().map(kit->{
            var path="arena."+LegacyKits.path(kit);
            var model=Key.key(menus.getString(path+".material").toLowerCase(Locale.ROOT));
            return MatchFlow.queueLabel(model,text.parse(menus.getString(path+".name")));
        }).toList();
        var plain=PlainTextComponentSerializer.plainText();
        var forward=plain.serialize(MatchFlow.queueStatus(template,labels));
        var reverse=plain.serialize(MatchFlow.queueStatus(template,labels.reversed()));
        assertTrue(forward.contains(" 普通起床战争 · ")&&forward.endsWith(" 道具起床战争"),forward);
        assertTrue(reverse.contains(" 道具起床战争 · ")&&reverse.endsWith(" 普通起床战争"),reverse);
        assertFalse(forward.contains("{kits}")||reverse.contains("{kits}"));
    }
}

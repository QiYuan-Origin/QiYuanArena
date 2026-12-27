package cn.qiyuan.arena;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.object.SpriteObjectContents;

/** The item atlas contains flat sprites, not every model (e.g. special banner models). */
final class QueueSprites {
    private QueueSprites() {}
    private static final Set<String> ITEMS = read();
    private static final Key TNT = Key.key("minecraft:tnt");
    private static final Key RED_BED = Key.key("minecraft:red_bed");
    private static Set<String> read() {
        try (var stream=Objects.requireNonNull(QueueSprites.class.getResourceAsStream("/queue-sprites.txt"))) {
            return new String(stream.readAllBytes(),StandardCharsets.UTF_8).lines().collect(Collectors.toUnmodifiableSet());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
    static boolean hasItemTexture(Key key){
        return "minecraft".equals(key.namespace())&&ITEMS.contains(key.value());
    }
    static boolean supported(Key model){
        return TNT.equals(model)||RED_BED.equals(model)||hasItemTexture(model);
    }
    static SpriteObjectContents sprite(Key model){
        // The vanilla TNT item uses a cube model. Its labelled face lives in the block atlas.
        if(TNT.equals(model))return ObjectContents.sprite(Key.key("minecraft:blocks"),Key.key("minecraft:block/tnt_side"));
        // The bed is a special model. Use its vanilla particle texture instead of the unfolded entity skin.
        if(RED_BED.equals(model))return ObjectContents.sprite(Key.key("minecraft:blocks"),Key.key("minecraft:block/red_wool"));
        String item=hasItemTexture(model)?model.value():"paper";
        return ObjectContents.sprite(Key.key("minecraft:items"),Key.key("minecraft:item/"+item));
    }
}

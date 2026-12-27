package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.datacomponent.item.consumable.ConsumeEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.enchantments.Enchantment;
import io.papermc.paper.datacomponent.item.ItemContainerContents;
import org.bukkit.inventory.EquipmentSlot;
import io.papermc.paper.datacomponent.DataComponentTypes;

/** Owner's preset overrides run before personal slot permutations. Never issue a menu icon as equipment. */
final class StudioKits {
    private StudioKits(){}
    private static final List<EquipmentSlot> ARMOR=List.of(EquipmentSlot.FEET,EquipmentSlot.LEGS,EquipmentSlot.CHEST,EquipmentSlot.HEAD);
    private static final Set<String> KEYS=Set.of("contents","charge","unbreakable","max-durability","durability","material","source","deleted","count","enchantments","potion","potion-color","leather-color","potion-stack","effects","omen-level","flight","name","lore","glint");
    static void validate(String id,ConfigurationSection page){
        String k=id.substring(4);
        if(!Loadouts.known(k)||Loadouts.ROGUE.equals(k)||page.getInt("size")!=41||
                !Set.of("size","order","slots").containsAll(page.getKeys(false)))throw new IllegalArgumentException("未知预置装备："+id);
        Studio.order(page,41);
        var entries=page.getConfigurationSection("slots");
        if(entries==null)return;
        for(String key:entries.getKeys(false)){
            var item=entries.getConfigurationSection(key);
            if(!key.matches("[0-9]|[1-3][0-9]|40")||item==null||!KEYS.containsAll(item.getKeys(false))||
                    item.contains("source")&&(!item.isInt("source")||item.getInt("source")<0||item.getInt("source")>40)||
                    item.contains("count")&&(!item.isInt("count")||item.getInt("count")<1||item.getInt("count")>99)||
                    item.contains("deleted")&&!item.isBoolean("deleted")||item.contains("glint")&&!item.isBoolean("glint")||
                    item.contains("name")&&!item.isString("name")||item.contains("lore")&&!item.isList("lore")||
                    item.contains("enchantments")&&!item.isConfigurationSection("enchantments"))
                throw new IllegalArgumentException("装备配置错误："+id+" / "+key);
            validateExtras(item, false);
        }
    }
    static boolean isBox(Material type) {
        return type.name().equals("SHULKER_BOX") || type.name().endsWith("_SHULKER_BOX");
    }
    private static final Set<String> AMMO=Set.of("none","arrow","spectral_arrow","tipped_arrow","firework_rocket");
    static void validateExtras(ConfigurationSection item, boolean inside) {
        KitItems.Durability.parse(item.getValues(false));
        if(item.contains("potion-color")&&(!item.isString("potion-color")||!item.isString("potion")
                ||!item.getString("potion-color","").matches("#[a-fA-F0-9]{6}")))
            throw new IllegalArgumentException("药水颜色和配方无效。");
        if(item.contains("leather-color")){
            KitItems.leatherColor(item.get("leather-color"));
            if(item.contains("material"))KitItems.requireDyeableArmor(Material.matchMaterial(item.getString("material","")));
        }
        if(item.contains("unbreakable")&&!item.isBoolean("unbreakable"))
            throw new IllegalArgumentException("无法损坏必须为布尔值。");
        if(item.contains("charge")){
            var charge=item.getConfigurationSection("charge");
            if(charge==null||!AMMO.contains(charge.getString("material",""))
                    ||!Set.of("material","flight","potion","effects").containsAll(charge.getKeys(false)))
                throw new IllegalArgumentException("弩装填配置无效。");
            String type=charge.getString("material","");
            if(type.equals("tipped_arrow")!=charge.contains("potion") || charge.contains("effects")&&!type.equals("tipped_arrow")
                    ||charge.contains("flight")&&!type.equals("firework_rocket"))
                throw new IllegalArgumentException("弹药与物品属性不匹配。");
            if(!type.equals("none"))KitItems.parse(charge.getValues(false),0);
        }
        if(!item.contains("contents"))return;
        var contents=item.getConfigurationSection("contents");
        if(inside||contents==null)throw new IllegalArgumentException("潜影盒不能嵌套。");
        for(String key:contents.getKeys(false)){
            var child=contents.getConfigurationSection(key);
            if(!key.matches("[0-9]|1[0-9]|2[0-6]")||child==null||!child.isString("material")
                    ||!KEYS.containsAll(child.getKeys(false))||child.contains("source")||child.contains("deleted")
                    ||child.contains("count")&&!child.isInt("count")||child.contains("name")&&!child.isString("name")
                    ||child.contains("lore")&&!child.isList("lore")||child.contains("glint")&&!child.isBoolean("glint")
                    ||child.getString("material","").toLowerCase(Locale.ROOT).endsWith("shulker_box"))
                throw new IllegalArgumentException("潜影盒格子错误："+key);
            validateExtras(child,true);
            spec(child,Integer.parseInt(key));
        }
    }
    static KitItems.Spec spec(ConfigurationSection cfg,int n){
        var values=new HashMap<>(cfg.getValues(false));
        if(cfg.contains("enchantments"))values.put("enchantments",Objects.requireNonNull(cfg.getConfigurationSection("enchantments")).getValues(false));
        values.put("amount",cfg.getInt("count",1));
        return KitItems.parse(values,n);
    }
    static void loadBow(ItemStack item,ItemStack projectile) {
        if(item.getType()!=Material.CROSSBOW)throw new IllegalArgumentException("只有弩可以装填。");
        int count=item.containsEnchantment(Enchantment.MULTISHOT)?3:1;
        item.editMeta(CrossbowMeta.class,meta->meta.setChargedProjectiles(projectile==null?List.of():Collections.nCopies(count,projectile)));
    }
    static void setContents(ItemStack item,ItemStack[] storage) {
        if(!isBox(item.getType())||storage.length!=27)throw new IllegalArgumentException("潜影盒需要 27 格。");
        var contents=new ArrayList<ItemStack>(27);
        for(var stack:storage){
            if(stack!=null&&isBox(stack.getType()))throw new IllegalArgumentException("潜影盒不能嵌套。");
            contents.add(stack==null?ItemStack.empty():stack.clone());
        }
        item.setData(DataComponentTypes.CONTAINER,ItemContainerContents.containerContents(contents));
    }
    static void extras(ArenaPlugin plugin, ItemStack item, ConfigurationSection cfg){
        if(cfg.contains("unbreakable")){
            if(KitItems.Durability.read(item)==null)throw new IllegalArgumentException("此物品没有耐久度。");
            item.editMeta(m->m.setUnbreakable(cfg.getBoolean("unbreakable")));
        }
        var charge=cfg.getConfigurationSection("charge");
        if(charge!=null)loadBow(item,"none".equals(charge.getString("material"))?null:spec(charge,0).create());
        var contents=cfg.getConfigurationSection("contents");
        if(contents!=null){
            var storage=new ItemStack[27];
            for(String key:contents.getKeys(false)){
                int slot=Integer.parseInt(key);
                var entry=Objects.requireNonNull(contents.getConfigurationSection(key));
                ItemStack child=spec(entry,slot).create();
                extras(plugin,child,entry);
                storage[slot]=child;
            }
            setContents(item,storage);
        }
        if(cfg.isString("name"))item.setData(DataComponentTypes.CUSTOM_NAME,Studio.label(plugin,cfg.getString("name","")));
        if(cfg.isList("lore"))item.lore(cfg.getStringList("lore").stream().map(t->Studio.label(plugin,t)).toList());
        if(cfg.isBoolean("glint"))item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE,cfg.getBoolean("glint"));
    }

    // Only the named UHC preset gets food components. Moving it does not change its identity.
    static boolean goldenHead(ItemStack item) {
        return item!=null && item.getType()==Material.PLAYER_HEAD && item.hasData(DataComponentTypes.CONSUMABLE)
                && item.hasData(DataComponentTypes.FOOD);
    }
    static void personalize(Player player,ItemStack[] items) {
        for(ItemStack item:items) if(goldenHead(item))
            item.setData(DataComponentTypes.PROFILE,ResolvableProfile.resolvableProfile(Nicknames.profile(player)));
    }
    private static void goldenHeadFood(ItemStack item) {
        item.unsetData(DataComponentTypes.EQUIPPABLE);
        item.setData(DataComponentTypes.FOOD,FoodProperties.food().nutrition(4).saturation(9.6f).canAlwaysEat(true));
        item.setData(DataComponentTypes.CONSUMABLE,Consumable.consumable().consumeSeconds(1.6f)
            .addEffect(ConsumeEffect.applyStatusEffects(List.of(
                new PotionEffect(PotionEffectType.ABSORPTION,100,2),
                new PotionEffect(PotionEffectType.REGENERATION,1200,0)),1.0f)));
    }

    static void verify(ArenaPlugin plugin,ConfigurationSection file){
        var pages=Objects.requireNonNull(file.getConfigurationSection("pages"));
        for(String id:pages.getKeys(false)){
            if(!id.startsWith("kit-")||Studio.retiredPage(id))continue;
            String k=id.substring(4);
            var raw=Loadouts.flash(k)?plugin.flash.rawKit(Loadouts.flashId(k)):switch(k){
                case LegacyKits.POT -> plugin.games.kit("pot");
                case "sword" -> plugin.duels.swordKit();
                default -> plugin.games.rawKit(k.equals("vanilla")?"crystal":k);
            };
            apply(plugin,file,k,raw);
        }
    }
    static ItemStack[] apply(ArenaPlugin plugin,ConfigurationSection file,String k,ItemStack[] raw){
        if(Loadouts.retired(k))throw new IllegalArgumentException("装备预设不存在。");
        if(Loadouts.ROGUE.equals(k))return raw;
        ItemStack[] items=template(plugin,file,k,raw);
        var overrides=plugin.files.kits.getConfigurationSection("admin-overrides."+k);
        if(overrides!=null)for(String key:overrides.getKeys(false)){
            int index=Integer.parseInt(key);
            if(index<0||index>=41)throw new IllegalArgumentException("无效的预设格子："+key);
            if("empty".equals(overrides.get(key)))items[index]=null;
            else items[index]=Objects.requireNonNull(overrides.getItemStack(key),"装备预设无效："+k+" / "+key).clone();
        }
        return items;
    }
    private static ItemStack[] template(ArenaPlugin plugin,ConfigurationSection file,String k,ItemStack[] raw){
        var page=file.getConfigurationSection("pages.kit-"+k);
        if(page==null)return raw;
        var result=new ItemStack[41];
        int[] order=Studio.order(page,41);
        for(int i=0;i<41;i++){
            int n=order[i];
            var cfg=Studio.item(page,n);
            if(cfg!=null&&cfg.getBoolean("deleted"))continue;
            var base=raw[cfg==null?n:cfg.getInt("source",n)];
            ItemStack item=base==null?null:base.clone();
            if(cfg!=null){
                if(cfg.contains("material")){
                    item=spec(cfg,n).create(k);
                }else if(item==null||cfg.contains("enchantments")||cfg.contains("potion")||cfg.contains("flight")||cfg.contains("potion-stack")||cfg.contains("effects")||cfg.contains("omen-level")){
                    throw new IllegalArgumentException("此格需选择装备材质："+k+" / "+i);
                }
                if (!cfg.contains("material") && cfg.contains("max-durability")) {
                    // Keep the original factory components (including Flash capabilities).
                    KitItems.Durability.parse(cfg.getValues(false)).apply(item);
                }
                if (!cfg.contains("material") && cfg.contains("leather-color")) {
                    KitItems.requireDyeableArmor(item.getType());
                    KitItems.applyLeatherColor(item,KitItems.leatherColor(cfg.get("leather-color")));
                }
                if(cfg.contains("count")){
                    if(cfg.getInt("count")>item.getMaxStackSize())throw new IllegalArgumentException("数量超过堆叠上限："+k+" / "+i);
                    item.setAmount(cfg.getInt("count"));
                }
                extras(plugin,item,cfg);
                if(k.equals("uhc") && item.getType()==Material.PLAYER_HEAD
                        && cfg.getString("name","").replaceAll("(?i)[&§][0-9A-FK-OR]","").equals("金头")){
                    goldenHeadFood(item);
                    if(!cfg.isList("lore"))item.lore(plugin.files.menus.getStringList("party-ui.golden-head-lore")
                            .stream().map(line->Studio.label(plugin,line)).toList());
                }
            }
            if(item==null||item.getType()==Material.AIR)continue;
            if(i>=36&&i<=39){
                var equip=item.getData(DataComponentTypes.EQUIPPABLE);
                if(equip==null||equip.slot()!=ARMOR.get(i-36)||item.getAmount()!=1||k.equals("vanilla")&&!FreeKit.fits(i,item.getType()))
                    throw new IllegalArgumentException("护甲位置不匹配："+k+" / "+i);
            }
            result[i]=item;
        }
        if(Arrays.stream(result).allMatch(Objects::isNull))throw new IllegalArgumentException("预置装备不能为空："+k);
        return result;
    }
}

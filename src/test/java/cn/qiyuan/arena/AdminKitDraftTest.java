package cn.qiyuan.arena;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdminKitDraftTest {
    private static final class Stack extends ItemStack {
        private final String data;
        private int amount;
        Stack(String data,int amount){this.data=data;this.amount=amount;}
        @Override public Stack clone(){return new Stack(data,amount);}
        @Override public boolean isEmpty(){return amount==0;}
        @Override public int getAmount(){return amount;}
        @Override public void setAmount(int value){amount=value;}
        @Override public int getMaxStackSize(){return 64;}
        @Override public boolean isSimilar(ItemStack stack){return stack instanceof Stack other&&data.equals(other.data);}
        @Override public Stack asQuantity(int qty){return new Stack(data,qty);}
    }

    @Test void editorRestoresAllNineHotbarSlotsAndKeepsCustomOrder() throws Exception {
        var studio=ConfigTest.resource("menus/studio.yml");
        var page=Objects.requireNonNull(studio.getConfigurationSection("pages.editor"));
        int[] published=Studio.order(page,54);
        assertArrayEquals(Studio.editorOrder(null),published);
        assertArrayEquals(IntStream.range(0,9).toArray(),Arrays.copyOfRange(published,36,45));
        assertEquals(41,Arrays.stream(published).filter(slot->slot<AdminKitDraft.SIZE).distinct().count());
        int[] old=published.clone();
        for(int slot=5;slot<=8;slot++){
            old[slot]=slot;
            old[slot+36]=slot+36;
        }
        page.set("order",Arrays.stream(old).boxed().toList());
        assertArrayEquals(published,Studio.editorOrder(page));
        old[5]=old[9];old[9]=5;
        page.set("order",Arrays.stream(old).boxed().toList());
        assertArrayEquals(old,Studio.editorOrder(page));
    }

    @Test void swappingAndRemovingUsesDraftCopies(){
        var original=new ItemStack[AdminKitDraft.SIZE];
        original[5]=new Stack("custom properties",12);
        original[8]=new Stack("other metadata",7);
        var edit=new AdminKitDraft(original);
        edit.take(5);
        edit.place(8);
        assertEquals(12,edit.items[8].getAmount());
        assertEquals(7,edit.items[5].getAmount());
        assertTrue(edit.items[8].isSimilar(original[5]));
        edit.take(8);
        edit.discard();
        assertNull(edit.items[8]);
        assertEquals(7,original[8].getAmount());
    }

    @Test void copyingAndDistributingLeavesBackpackIntact(){
        var edit=new AdminKitDraft(new ItemStack[AdminKitDraft.SIZE]);
        var backpack=new Stack("custom properties",9);
        edit.copy(backpack);
        assertNotSame(backpack,edit.carried);
        edit.distribute(edit.carried,Map.of(5,4,8,4),true);
        assertEquals(4,edit.items[5].getAmount());
        assertEquals(4,edit.items[8].getAmount());
        edit.place(7);
        assertEquals(1,edit.items[7].getAmount());
        assertEquals(9,backpack.getAmount());
        assertTrue(edit.items[7].isSimilar(backpack));
    }

    @Test void savingReturnsUnplacedItemsToTheirKitSlot(){
        var original=new ItemStack[AdminKitDraft.SIZE];
        original[5]=new Stack("custom properties",9);
        var edit=new AdminKitDraft(original);
        edit.take(5);
        edit.placeOne(5,edit.carried,true);
        edit.distribute(edit.carried,Map.of(6,4),true);
        edit.settle();
        assertEquals(5,edit.items[5].getAmount());
        assertEquals(4,edit.items[6].getAmount());
        assertEquals(9,original[5].getAmount());
        assertNull(edit.carried);
    }

    @Test void mapPoolTypesCanBeDisabledIndependentlyAndKeepOneMapPerPool(){
        var edit=new AdminKitDraft(new ItemStack[AdminKitDraft.SIZE]);
        var solo=java.util.List.of("round-a","round-b","shared");
        var duo=java.util.List.of("large-a","shared");
        assertTrue(edit.canDisable("round-a",solo,edit.disabledSoloMaps));
        edit.disabledSoloMaps.add("round-a");
        edit.disabledSoloMaps.add("round-b");
        assertFalse(edit.canDisable("shared",solo,edit.disabledSoloMaps));
        assertTrue(edit.canDisable("shared",duo,edit.disabledDuoMaps));
        edit.disabledDuoMaps.add("shared");
        assertFalse(edit.disabledSoloMaps.contains("shared"));
        assertFalse(edit.canDisable("large-a",duo,edit.disabledDuoMaps));
        edit.disabledDuoMaps.remove("shared");
        assertTrue(edit.canDisable("large-a",duo,edit.disabledDuoMaps));
    }

    @Test void matchSettingsAreStagedAndRoundTripIndependently() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var kits=ConfigTest.resource("kits.yml");
        kits.set("admin-disabled-maps.sword",java.util.List.of("r06","m02"));
        var draft=new AdminKitDraft(new ItemStack[41]);
        draft.loadMatchSettings(config,kits,"sword");
        assertEquals(2,draft.wins);
        draft.adjustWins(false,true);
        draft.disabledDuoMaps.remove("m02");
        draft.soloPool=AdminKitDraft.Pool.MACE;
        draft.duoPool=AdminKitDraft.Pool.CRYSTAL;
        assertEquals(2,MatchFlow.kitWins(config,kits,"sword"));
        assertTrue(AdminKitDraft.blocked(kits,"sword",true).contains("m02"));
        draft.saveMatchSettings(kits);
        var reloaded=new org.bukkit.configuration.file.YamlConfiguration();
        reloaded.loadFromString(kits.saveToString());
        var next=new AdminKitDraft(new ItemStack[41]);
        next.loadMatchSettings(config,reloaded,"sword");
        assertEquals(7,next.wins);
        assertEquals(7,MatchFlow.kitWins(config,reloaded,"sword"));
        assertEquals(Games.LargeMode.MACE,next.soloPool.resolve(null));
        assertEquals(Games.LargeMode.CRYSTAL,next.duoPool.resolve(Games.LargeMode.MACE));
        assertTrue(next.disabledSoloMaps.contains("m02"));
        assertFalse(next.disabledDuoMaps.contains("m02"));
        for(int i=0;i<30;i++)next.adjustWins(true,true);
        assertEquals(1,next.wins);
        for(int i=0;i<30;i++)next.adjustWins(false,true);
        assertEquals(99,next.wins);
        next.resetMatchSettings();
        next.saveMatchSettings(reloaded);
        assertEquals(2,MatchFlow.kitWins(config,reloaded,"sword"));
        assertEquals(AdminKitDraft.Pool.DEFAULT,AdminKitDraft.Pool.read(reloaded,"sword",false));
        assertTrue(AdminKitDraft.blocked(reloaded,"sword",true).isEmpty());
    }

    @Test void unpublishedCustomKitCanBeEditedBeforeItIsIndexed() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var kits=ConfigTest.resource("kits.yml");
        var draft=new AdminKitDraft(new ItemStack[41]);
        draft.loadMatchSettings(config,kits,"archer-new");
        assertEquals(config.getInt("duels.rounds-to-win"),draft.wins);
        draft.adjustWins(false,false);
        draft.saveMatchSettings(kits);
        assertEquals(draft.wins,MatchFlow.kitWins(config,kits,"archer-new"));
    }

    @Test void winsUseCanonicalKitIdsForAliases() throws Exception {
        var config=ConfigTest.resource("config.yml");
        var kits=ConfigTest.resource("kits.yml");
        kits.set("admin-rounds-to-win.vanilla",9);
        assertEquals(9,MatchFlow.kitWins(config,kits,"Crystal"));
        kits.set("admin-rounds-to-win.legacy",5);
        assertEquals(5,MatchFlow.kitWins(config,kits,"1.8"));
    }

    @Test void mapTypeAndWinsHaveDistinctLiveControls() throws Exception {
        var menu=ConfigTest.resource("menus/main.yml");
        var editor=ConfigTest.resource("menus/studio.yml").getConfigurationSection("pages.editor");
        var order=Studio.editorOrder(editor);
        assertEquals(49,order[45]);
        assertEquals(AdminKitDraft.WINS_SLOT,order[49]);
        assertEquals(5,java.util.Set.of(47,49,51,53,AdminKitDraft.WINS_SLOT).size());
        assertEquals(5,java.util.Set.of(45,49,53,menu.getInt("pvp.maps.solo-type.slot"),menu.getInt("pvp.maps.duo-type.slot")).size());
        for(boolean duo:java.util.List.of(true,false)){
            for(var type:AdminKitDraft.Pool.choices(duo)){
                assertTrue(menu.isString("pvp.maps.types."+type.name()));
                assertSame(type,type.cycle(duo,false).cycle(duo,true));
                if(duo)assertNotEquals(AdminKitDraft.Pool.ROUND,type);
            }
        }
    }

    @Test void kitIconCopiesTheCompleteItemAndCanReturnToItsDefault(){
        var items=new ItemStack[AdminKitDraft.SIZE];
        var defaultIcon=new Stack("default icon components",1);
        var edit=new AdminKitDraft(items,defaultIcon,false,defaultIcon);
        var chosen=new Stack("custom icon components",5);
        edit.setIcon(chosen);
        assertNotSame(chosen,edit.icon);
        assertTrue(edit.customIcon);
        assertTrue(edit.icon.isSimilar(chosen));
        assertEquals(5,edit.icon.getAmount());

        edit.resetIcon();
        assertFalse(edit.customIcon);
        assertNotSame(defaultIcon,edit.icon);
        assertTrue(edit.icon.isSimilar(defaultIcon));
    }

    @Test void iconAndControlCellsAreNotKitItemSlots(){
        assertTrue(AdminKitDraft.isItemSlot(0));
        assertTrue(AdminKitDraft.isItemSlot(40));
        assertFalse(AdminKitDraft.isItemSlot(41));
        assertFalse(AdminKitDraft.isItemSlot(47));
        assertFalse(AdminKitDraft.isItemSlot(null));
    }
}

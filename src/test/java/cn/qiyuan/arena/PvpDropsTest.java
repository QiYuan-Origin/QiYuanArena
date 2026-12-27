package cn.qiyuan.arena;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PvpDropsTest {
    private static final class Stack extends ItemStack {
        private int amount;
        Stack(int amount){this.amount=amount;}
        @Override public int getAmount(){return amount;}
        @Override public void setAmount(int value){amount=value;}
        @Override public boolean isEmpty(){return amount==0;}
        @Override public Stack clone(){return new Stack(amount);}
    }

    @Test void eventDropsPreserveWholeStacksAndNeverShareTheirMutableState(){
        var original=new Stack(48);
        var rolls=new ArrayDeque<>(List.of(49,50));
        var drops=PvpDrops.select(java.util.Arrays.asList(null,new Stack(0),original,new Stack(2)),50,rolls::removeFirst);
        assertTrue(rolls.isEmpty());
        assertEquals(1,drops.size());
        assertNotSame(original,drops.getFirst());
        assertEquals(48,drops.getFirst().getAmount());
        drops.getFirst().setAmount(1);
        assertEquals(48,original.getAmount());
    }

    @Test void chanceAppliesIndependentlyToEachOccupiedItemSlot() {
        var occupied=List.of(true,false,true,true,false);
        var rolls=new ArrayDeque<>(List.of(4,5,99));
        var selected=PvpDrops.selectIndexes(occupied.size(),occupied::get,50,rolls::removeFirst);
        assertEquals(List.of(0,2),selected);
        assertTrue(rolls.isEmpty());
    }

    @Test void zeroAndOneHundredPercentAreExactAndSkipEmptySlots() {
        var occupied=List.of(true,false,true);
        var calls=new AtomicInteger();
        assertTrue(PvpDrops.selectIndexes(occupied.size(),occupied::get,0,()->{calls.incrementAndGet();return 0;}).isEmpty());
        var all=PvpDrops.selectIndexes(occupied.size(),occupied::get,100,()->{calls.incrementAndGet();return 99;});
        assertEquals(List.of(0,2),all);
        assertEquals(0,calls.get());
    }

    @Test void chanceIsBoundedAndInvalidRollsFail() {
        assertTrue(PvpDrops.selectIndexes(1,index->true,-4,()->0).isEmpty());
        assertEquals(List.of(0),PvpDrops.selectIndexes(1,index->true,200,()->100));
        assertFalse(PvpDrops.passes(50,-1));
        assertFalse(PvpDrops.passes(50,100));
    }
}

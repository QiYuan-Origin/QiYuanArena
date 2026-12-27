package cn.qiyuan.arena;

import java.util.*;

/** The Studio draft stores logical identities, not the compacted view of one player's available Kits. */
record KitMenuLayout(int[] order, Map<Integer,String> entries, Set<Integer> plain,
                     int capacity, int index, int count, int previous, int next) {
    private record Entry(int logical, String kit) {}
    private record Footer(int logical, int column, int rank) {}

    static KitMenuLayout project(Studio.PageStyle style, int size, int watchSlot, int duelControl, int duelPosition,
                                 Set<Integer> controls, Set<Integer> panes,
                                 Map<Integer,String> identities, List<String> available,
                                 String selected, int requested) {
        var rows=style.field("rows");
        int visible=rows==null?size:rows.getInt("rows",size/9)*9;
        int[] order=Studio.order(style.field("order"),Studio.capacity(rows,size));
        if(style.id().equals("arena-settings-queue")&&controls.contains(31))Studio.alignSpecial(order);
        if(watchSlot>=0&&Studio.indexOfSlot(order,watchSlot)>=visible)Studio.alignWatchCorner(order,watchSlot,visible);
        // The published Duel draft renders logical 49 at physical 53. Reserve the
        // visible destination before assigning navigation or compacting Kits.
        if(duelControl>=0){
            int from=Studio.indexOfSlot(order,duelControl);
            int to=Math.clamp(duelPosition,0,visible-1);
            if(from<0)throw new IllegalArgumentException("对决发送按钮槽位无效。");
            order[from]=order[to];
            order[to]=duelControl;
        }
        var body=new ArrayList<Integer>();
        var footer=new ArrayList<Footer>();
        var free=new ArrayDeque<Integer>();
        var retired=new ArrayList<Integer>();
        var entries=new LinkedHashMap<Integer,String>();
        var choices=new ArrayList<Entry>();
        var allowed=new HashSet<>(available);
        allowed.removeIf(Loadouts::retired);
        // Visit even the hidden rows. Shrinking a chest changes capacity, not Kit identity.
        for(int i=0;i<order.length;i++){
            int n=order[i];
            String kit=identities.get(n);
            boolean nativeKit=kit!=null&&allowed.contains(kit);
            var patch=style.slot(n);
            boolean reserved=patch!=null&&(patch.getBoolean("deleted")||patch.getBoolean("decoration")
                    ||patch.contains("source")||Studio.TRIGGERS.stream().anyMatch(patch::contains));
            boolean atFooter=i>=visible-9&&i<visible&&n!=watchSlot&&!controls.contains(n)&&kit==null;
            if(controls.contains(n)||panes.contains(n)||reserved){
                // Keep the native backing item for Studio copies and explicit click actions.
                if(nativeKit&&reserved&&!controls.contains(n)&&!panes.contains(n))entries.put(n,kit);
                if(atFooter&&Studio.blankPane(patch))footer.add(new Footer(n,i%9,1));
                else if(atFooter&&panes.contains(n)&&patch==null)footer.add(new Footer(n,i%9,0));
                continue;
            }
            if(nativeKit)choices.add(new Entry(n,kit));
            if(i>=visible)continue;
            boolean old=retired(style.id(),n);
            if(atFooter&&(patch==null||old))footer.add(new Footer(n,i%9,0));
            if(Studio.border(i,visible))continue;
            body.add(i);
            if(!nativeKit){
                if(old||kit!=null)retired.add(n);
                else free.add(n);
            }
        }
        for(String kit:available)if(allowed.contains(kit)&&!identities.containsValue(kit))choices.add(new Entry(-1,kit));
        int capacity=body.size();
        if(capacity==0&&!choices.isEmpty())throw new IllegalArgumentException("请在菜单中为 Kit 留出可用的内容格。");
        int count=capacity==0?1:Math.max(1,Math.ceilDiv(choices.size(),capacity));
        if(footer.size()<Math.min(2,count-1))
            throw new IllegalArgumentException("请在菜单底栏为翻页按钮留出空格或普通灰色玻璃板。");
        int index=Math.clamp(requested,0,count-1);
        if(requested<0&&capacity>0){
            for(int i=0;i<choices.size();i++)if(choices.get(i).kit().equals(selected)){index=i/capacity;break;}
        }
        var slice=choices.subList(index*capacity,Math.min(choices.size(),(index+1)*capacity));
        var used=new HashSet<Integer>();
        for(Entry e:slice)used.add(e.logical());
        // Give new Kits stable empty logical slots before borrowing obsolete or off-page slots.
        free.addAll(retired);
        for(int i:body){
            int n=order[i];
            if(identities.containsKey(n)&&allowed.contains(identities.get(n))&&!used.contains(n))free.add(n);
        }
        var plain=new HashSet<Integer>();
        for(int i=0;i<slice.size();i++){
            Entry e=slice.get(i);
            int n=e.logical()<0?free.removeFirst():e.logical();
            if(e.logical()<0&&(index>0||retired.contains(n)||identities.containsKey(n)))plain.add(n);
            entries.put(n,e.kit());
            // Move the logical slot itself so icon, sound, click, counter and model stay together.
            int target=body.get(i);
            for(int from=0;from<order.length;from++)if(order[from]==n){
                order[from]=order[target];
                order[target]=n;
                break;
            }
        }
        int previous=index>0?navigation(footer,3):-1;
        int next=index+1<count?navigation(footer,5):-1;
        return new KitMenuLayout(order,entries,plain,capacity,index,count,previous,next);
    }

    private static boolean retired(String id,int slot){
        return switch(id){
            case "arena-settings-team" -> slot==21||slot==22;
            case "arena-settings-queue" -> slot==23||slot==24;
            case "arena-settings-duel" -> slot==23;
            default -> false;
        };
    }

    private static int navigation(List<Footer> candidates,int column){
        Footer best=Collections.min(candidates,Comparator.comparingInt(Footer::rank)
                .thenComparingInt(slot->Math.abs(slot.column()-column)).thenComparingInt(Footer::column));
        candidates.remove(best);
        return best.logical();
    }
}

package cn.qiyuan.arena;

import java.util.regex.Pattern;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.util.BlockVector;

/** Fixed geometry shared by the modern and 1.8 solo BedFight queues and every BD template. */
final class BedWars {
    static final String KIT="bedwars", ITEMS="bedwars-items";
    static final String LEGACY="legacy-bedwars", LEGACY_ITEMS="legacy-bedwars-items";
    static final java.util.List<String> MODERN=java.util.List.of(KIT,ITEMS);
    private static final Pattern ISLAND=Pattern.compile("bd[0-9]{2}");
    private BedWars(){}

    static boolean modern(String id){return KIT.equals(id)||ITEMS.equals(id);}
    static boolean kit(String id){return modern(id)||LEGACY.equals(id)||LEGACY_ITEMS.equals(id);}
    static boolean active(Room r){return r!=null&&kit(r.matchKey);}
    static boolean items(Room r){return r!=null&&(ITEMS.equals(r.matchKey)||LEGACY_ITEMS.equals(r.matchKey));}
    static PvpRules rules(PvpRules pvp){
        return pvp.withCrafting(false).withPlacing(true).withMining(true).withPlayerDropChance(0);
    }
    static boolean island(String id){return id!=null&&ISLAND.matcher(id).matches();}
    static boolean bedAlive(Room r,int team){return active(r)&&(team==0||team==1)&&!r.brokenBeds.contains(team);}
    static int bedTeam(int x,int y,int z){
        if(y!=64||z!=3)return -1;
        return x==-24||x==-23?0:x==23||x==22?1:-1;
    }
    static boolean insideColumn(int x,int z){return x>=-56&&x<56&&z>=-32&&z<32;}
    static boolean inside(int x,int y,int z){
        return insideColumn(x,z)&&y>=62&&y<=95;
    }
    static int layer(int x,int y,int z){
        // Mirror at x=-0.5. Both half-block pillow states share one Manhattan shell.
        if(!inside(x,y,z))return -1;
        int u=x<0?-1-x:x;
        return Math.min(Math.abs(u-22),Math.abs(u-23))+Math.abs(y-64)+Math.abs(z-3);
    }
    static boolean shell(int x,int y,int z){
        int d=layer(x,y,z);
        return d==1||d==2;
    }
    static boolean canEdit(Room r,Block b){
        if(!active(r)||b==null||b.getWorld()!=r.world)return false;
        int x=b.getX(),y=b.getY(),z=b.getZ();
        if(!inside(x,y,z))return false;
        if(r.bedBlocks.contains(new BlockVector(x,y,z)))return true;
        int d=layer(x,y,z);
        return d==1&&b.getType()==Material.OAK_PLANKS||d==2&&b.getType()==Material.END_STONE;
    }

    static void init(Room r){
        r.brokenBeds.clear();
        r.bedBlocks.clear();
        if(!island(r.map)||r.world==null||r.teams!=2||r.teamSize!=1)
            throw new IllegalArgumentException("起床战争需要双岛地图和两名单人选手。");
        for(int team=0;team<2;team++){
            int c=team==0?-31:30,sign=team==0?1:-1;
            for(int u=5;u<=10;u++)for(int y=62;y<=66;y++)for(int z=1;z<=5;z++){
                int x=c+sign*u,d=layer(x,y,z);
                if(d>2)continue;
                Block b=r.world.getBlockAt(x,y,z);
                boolean ok=d==0?b.getType()==(team==0?Material.RED_BED:Material.BLUE_BED)
                        && b.getBlockData() instanceof Bed bed
                        && bed.getFacing()==(team==0?BlockFace.EAST:BlockFace.WEST)
                        && bed.getPart()==(u==7?Bed.Part.FOOT:Bed.Part.HEAD)
                        :b.getType()==(d==1?Material.OAK_PLANKS:Material.END_STONE);
                if(!ok)throw new IllegalStateException("起床地图 "+r.map+" 的床或床防不完整，位置 "+x+", "+y+", "+z);
            }
        }
    }
}

package cn.qiyuan.arena;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WorldFilesTest {
    @TempDir Path dir;
    @Test void copiesTerrainAndEntitiesWithoutPlayersOrWorldIdentity() throws Exception {
        Path source=dir.resolve("source"),target=dir.resolve("target");
        String[] terrain={"region/r.0.0.mca","region/c.0.0.mcc","entities/r.0.0.mca","poi/r.0.0.mca","level.dat","data/map_0.dat","data/command_storage_arena.dat","DIM-1/region/r.0.0.mca","DIM-1/entities/r.0.0.mca","DIM1/region/r.0.0.mca","DIM1/poi/r.0.0.mca","datapacks/custom/pack.mcmeta"};
        for(String name:java.util.stream.Stream.concat(java.util.Arrays.stream(terrain),java.util.stream.Stream.of("uid.dat","session.lock","playerdata/user.dat","stats/user.json","advancements/user.json")).toList()){
            Path p=source.resolve(name);Files.createDirectories(p.getParent());Files.writeString(p,"original:"+name);
        }
        Maps.copy(source,target);
        for(String name:terrain)assertEquals(Files.readString(source.resolve(name)),Files.readString(target.resolve(name)));
        for(String name:new String[]{"uid.dat","session.lock","playerdata","stats","advancements"})assertFalse(Files.exists(target.resolve(name)));
        Files.writeString(target.resolve("region/r.0.0.mca"),"modified");assertTrue(Files.readString(source.resolve("region/r.0.0.mca")).startsWith("original:"));
    }
    @Test void refusesCleanupOutsideOwnedRoot(){assertThrows(java.io.IOException.class,()->Maps.remove(dir,dir.resolve("inside")));}
    @Test void refusesCleanupOfRootItself(){assertThrows(java.io.IOException.class,()->Maps.remove(dir,dir));}
    @Test void cleanupPreservesSibling() throws Exception {
        Path owned=dir.resolve("owned"),sibling=dir.resolve("keep");Files.createDirectories(owned.resolve("region"));Files.writeString(owned.resolve("region/chunk"),"test");Files.writeString(sibling,"keep");Maps.remove(owned,dir);assertFalse(Files.exists(owned));assertEquals("keep",Files.readString(sibling));
    }
}

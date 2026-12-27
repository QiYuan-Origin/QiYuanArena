package cn.qiyuan.arena;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.logging.Logger;
import java.util.zip.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

final class BundledArenasTest {
    private static final Logger LOG=Logger.getAnonymousLogger();
    static { LOG.setUseParentHandlers(false); }
    @TempDir Path root;

    @Test void shippedArchiveInstalls105MatchingPairsOnce()throws Exception{
        var defaults=new YamlConfiguration();
        try(var in=getClass().getResourceAsStream("/maps.yml")){
            assertNotNull(in);
            defaults.load(new InputStreamReader(in,StandardCharsets.UTF_8));
        }
        var current=new YamlConfiguration();
        current.loadFromString(defaults.saveToString());
        Path data=Files.createDirectory(root.resolve("plugin")),templates=data.resolve("templates");
        assertEquals(105,BundledArenas.install(data,root,defaults,current,
                ()->getClass().getResourceAsStream("/arena-worlds-105.zip"),LOG));
        try(var dirs=Files.list(templates)){assertEquals(105,dirs.count());}
        try(var dirs=Files.list(root)){assertEquals(106,dirs.count());}
        try(var zip=new ZipInputStream(getClass().getResourceAsStream("/arena-worlds-105.zip"))){
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                String name=entry.getName(),relative=name.substring("arena_edit_".length());
                Path world=root.resolve(name),template=templates.resolve(relative);
                assertFalse(Files.isSameFile(world,template));
                assertArrayEquals(zip.readAllBytes(),Files.readAllBytes(world),name);
                assertEquals(-1L,Files.mismatch(world,template),name);
            }
        }
        assertTrue(Files.isRegularFile(templates.resolve("sc03/datapacks/arena_sc03/pack.mcmeta")));
        Files.writeString(root.resolve("arena_edit_bd01/level.dat"),"owner");
        assertEquals(0,BundledArenas.install(data,root,defaults,current,()->fail("不应重新读取地图包"),LOG));
        assertEquals("owner",Files.readString(root.resolve("arena_edit_bd01/level.dat")));
    }

    @Test void neverInstallsAnUnpublishedRenamedOrOwnerDefinedMap()throws Exception{
        var defaults=oneMap();
        for(String field:List.of("world","display-name","published","published-spawns.0")){
            var current=oneMap();
            current.set("maps.bd01."+field,field.equals("published")?false:"owner");
            assertEquals(0,BundledArenas.install(root,root,defaults,current,()->fail(field),LOG));
        }
        assertFalse(Files.exists(root.resolve("arena_edit_bd01")));
        assertFalse(Files.exists(root.resolve("templates/bd01")));
    }

    @Test void recoverOnlyAnExactPartialInstallation()throws Exception{
        Path world=root.resolve("arena_edit_bd01"),template=root.resolve("templates/bd01");
        byte[] bytes=archive(null);
        assertEquals(1,install(bytes));
        Files.move(template,root.resolve("saved-template"));
        assertEquals(1,install(bytes));
        Files.move(world,root.resolve("saved-world"));
        assertEquals(1,install(bytes));
        Files.move(template,root.resolve("second-template"));
        Files.writeString(world.resolve("level.dat"),"owner-edited");
        assertEquals(0,install(bytes));
        assertFalse(Files.exists(template));
        assertEquals("owner-edited",Files.readString(world.resolve("level.dat")));
        Files.move(world,root.resolve("edited-world"));
        Files.move(root.resolve("saved-template"),template);
        Files.writeString(template.resolve("custom"),"not stock");
        assertEquals(0,install(bytes));
        assertFalse(Files.exists(world));
        assertEquals("not stock",Files.readString(template.resolve("custom")));
    }

    @Test void invalidEntryOrTruncationLeavesNoLiveDirectoriesAndCanRetry()throws Exception{
        for(String bad:List.of("arena_edit_bd01/../../escape","arena_edit_bd01/region/..\\escape",
                "arena_edit_bd01/C:/escape","arena_edit_bd04/level.dat","arena_edit_bd01/uid.dat",
                "arena_edit_bd01/playerdata/a","arena_edit_bd01/datapacks/arena_sc03/pack.mcmeta")){
            byte[] bytes=archive(bad);
            assertThrows(IOException.class,()->install(bytes),bad);
        }
        byte[] good=archive(null);
        assertThrows(IOException.class,()->install(new byte[0]));
        assertThrows(IOException.class,()->install(java.util.Arrays.copyOf(good,good.length/3)));
        assertThrows(IOException.class,()->install(archive(null,true)));
        assertFalse(Files.exists(root.resolve("arena_edit_bd01")));
        try(var dirs=Files.list(root.resolve("templates"))){assertEquals(0,dirs.count());}
        assertEquals(1,install(archive(null)));
    }

    private static YamlConfiguration oneMap(){
        var config=new YamlConfiguration();
        config.set("maps.bd01.world","arena_edit_bd01");
        config.set("maps.bd01.published",true);
        config.set("maps.bd01.display-name","海岸灯塔");
        config.set("maps.bd01.published-spawns.0",List.of(0,64,0,0,0));
        return config;
    }
    private int install(byte[] bytes)throws IOException{
        return BundledArenas.install(root,root,oneMap(),oneMap(),()->new ByteArrayInputStream(bytes),LOG);
    }
    private static byte[] archive(String bad)throws IOException{
        return archive(bad,false);
    }
    private static byte[] archive(String bad,boolean incomplete)throws IOException{
        var out=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(out)){
            for(String name:List.of("level.dat","region/r.-1.-1.mca","region/r.-1.0.mca","region/r.0.-1.mca","region/r.0.0.mca")){
                if(incomplete&&name.equals("region/r.0.0.mca"))continue;
                zip.putNextEntry(new ZipEntry("arena_edit_bd01/"+name));
                zip.write(name.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            if(bad!=null){
                zip.putNextEntry(new ZipEntry(bad));
                zip.write(1);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}

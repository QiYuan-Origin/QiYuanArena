package cn.qiyuan.arena;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.zip.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Install stock pairs only. Published templates must never be derived from a live editor world. */
final class BundledArenas {
    private static final String ZIP="arena-worlds-105.zip", PREFIX="arena_edit_";
    private static final Pattern ID=Pattern.compile("(?:bd|rt|sq|sc)[0-9]{2}");
    private static final Pattern WORLD_FILE=Pattern.compile("level\\.dat|(?:region|poi|entities)/r\\.-?[0-9]+\\.-?[0-9]+\\.mca");
    private static final Pattern FOUNTAIN=Pattern.compile("datapacks/arena_sc03/(?:pack\\.mcmeta|data/(?:minecraft/tags/function/load\\.json|arena_sc03/function/(?:load|tick|dispatch|frame/[0-9]+)\\.mcfunction))");
    private static final int MAX_FILE=8<<20;
    private BundledArenas(){}

    static void install(ArenaPlugin plugin){
        try(var input=plugin.getResource("maps.yml")){
            if(input==null)throw new IOException("缺少内置 maps.yml");
            var defaults=new YamlConfiguration();
            defaults.load(new InputStreamReader(input,StandardCharsets.UTF_8));
            int count=install(plugin.getDataFolder().toPath(),plugin.getServer().getWorldContainer().toPath(),
                    defaults,plugin.files.maps,()->plugin.getResource(ZIP),plugin.getLogger());
            if(count>0)plugin.getLogger().info("已安装内置地图 "+count+" 张。");
        }catch(IOException|InvalidConfigurationException failure){
            plugin.getLogger().log(Level.SEVERE,"内置地图安装失败，保留现有世界和模板，下次启动重试。",failure);
        }
    }

    static int install(Path data,Path container,YamlConfiguration defaults,YamlConfiguration current,
                       Supplier<InputStream> archive,Logger logger)throws IOException{
        Path worlds=container.toRealPath(),root=data.toRealPath(),templates=root.resolve("templates");
        Files.createDirectories(templates);
        if(!Files.isDirectory(templates,NOFOLLOW_LINKS)||!templates.toRealPath().equals(templates))
            throw new IOException("模板目录被重定向："+templates);
        var catalog=defaults.getConfigurationSection("maps");
        if(catalog==null)throw new IOException("内置地图清单缺失");
        Set<String> stock=new LinkedHashSet<>(),pending=new LinkedHashSet<>();
        for(String id:catalog.getKeys(false)){
            if(!ID.matcher(id).matches())continue;
            var record=catalog.getConfigurationSection(id);
            if(record==null||!record.getBoolean("published")||!(PREFIX+id).equals(record.getString("world")))continue;
            stock.add(id);
            if(Files.exists(worlds.resolve(PREFIX+id),NOFOLLOW_LINKS)&&Files.exists(templates.resolve(id),NOFOLLOW_LINKS))continue;
            var owner=current.getConfigurationSection("maps."+id);
            if(owner!=null&&fields(owner).equals(fields(record)))pending.add(id);
        }
        if(pending.isEmpty())return 0;
        Path stage=Files.createTempDirectory(templates,".arena-install-");
        try {
            try(var input=archive.get()){
                if(input==null)throw new IOException("缺少内置 "+ZIP);
                unpack(input,stage,stock,pending);
            }
            int installed=0;
            for(String id:pending){
                try{
                    if(publish(stage.resolve(id),worlds.resolve(PREFIX+id),templates.resolve(id)))installed++;
                    else logger.warning("保留与内置地图不同的已有目录，未混用世界与模板："+id);
                }catch(IOException failure){
                    logger.log(Level.WARNING,"内置地图 "+id+" 安装失败，下次启动重试。",failure);
                }
            }
            return installed;
        }finally{Maps.remove(stage,templates);}
    }

    // Compare only leaf values: Bukkit sections belong to different configuration instances.
    private static Map<String,Object> fields(ConfigurationSection record){
        var values=record.getValues(true);
        values.values().removeIf(ConfigurationSection.class::isInstance);
        return values;
    }

    private static void unpack(InputStream input,Path stage,Set<String> stock,Set<String> pending)throws IOException{
        Set<String> names=new HashSet<>();
        long remaining=256L<<20;
        try(var zip=new ZipInputStream(new BufferedInputStream(input))){
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                String name=entry.getName();
                int split=name.indexOf('/');
                if(!name.startsWith(PREFIX)||split<=PREFIX.length()||!names.add(name)||names.size()>4096)
                    throw new IOException("无效或重复的内置地图路径："+name);
                String id=name.substring(PREFIX.length(),split),file=name.substring(split+1);
                if(!stock.contains(id)||!(WORLD_FILE.matcher(file).matches()||id.equals("sc03")&&FOUNTAIN.matcher(file).matches()))
                    throw new IOException("未登记的内置地图文件："+name);
                byte[] bytes=zip.readNBytes(MAX_FILE+1);
                if(bytes.length==0||bytes.length>MAX_FILE||(remaining-=bytes.length)<0)
                    throw new IOException("内置地图文件大小无效："+name);
                if(!pending.contains(id))continue;
                Path target=stage.resolve(id).resolve(file);
                Files.createDirectories(target.getParent());
                Files.write(target,bytes,StandardOpenOption.CREATE_NEW);
            }
        }
        for(String id:pending){
            Path source=stage.resolve(id);
            if(!Maps.templateReady(source))throw new IOException("内置地图文件不完整："+id);
            // Every bundled arena spans the four Anvil regions around the origin.
            for(int x=-1;x<=0;x++)for(int z=-1;z<=0;z++)
                if(!Files.isRegularFile(source.resolve("region/r."+x+"."+z+".mca"),NOFOLLOW_LINKS))
                    throw new IOException("内置地图缺少地形区域："+id);
        }
    }

    private static boolean publish(Path source,Path world,Path template)throws IOException{
        boolean addWorld=Files.notExists(world,NOFOLLOW_LINKS),addTemplate=Files.notExists(template,NOFOLLOW_LINKS);
        if(!addWorld&&!addTemplate)return false;
        // After interruption between the two renames, only complete an exact stock pair.
        if(!addWorld&&!identical(source,world)||!addTemplate&&!identical(source,template))return false;
        if(addWorld){
            Path staging=Files.createTempDirectory(world.getParent(),".arena-world-");
            try{
                Maps.copy(source,staging);
                moveNew(staging,world);
            }finally{Maps.remove(staging,world.getParent());}
        }
        if(addTemplate)moveNew(source,template);
        return true;
    }

    private static void moveNew(Path source,Path target)throws IOException{
        if(!Files.notExists(target,NOFOLLOW_LINKS))throw new FileAlreadyExistsException(target.toString());
        Files.move(source,target,StandardCopyOption.ATOMIC_MOVE);
    }

    private static boolean identical(Path source,Path existing)throws IOException{
        if(!Files.isDirectory(existing,NOFOLLOW_LINKS)||!existing.toRealPath().equals(existing))return false;
        try(var paths=Files.walk(source)){
            for(Path path:paths.toList()){
                Path other=existing.resolve(source.relativize(path));
                if(Files.isDirectory(path,NOFOLLOW_LINKS)){
                    if(!Files.isDirectory(other,NOFOLLOW_LINKS)||!other.toRealPath().equals(other))return false;
                    try(var left=Files.list(path);var right=Files.list(other)){
                        if(left.count()!=right.count())return false;
                    }
                }else if(!Files.isRegularFile(other,NOFOLLOW_LINKS)||Files.mismatch(path,other)!=-1)return false;
            }
        }
        return true;
    }
}

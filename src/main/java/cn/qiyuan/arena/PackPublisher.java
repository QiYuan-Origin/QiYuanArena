package cn.qiyuan.arena;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import org.bukkit.Bukkit;

/** Owner-editable fonts/textures; a fresh metadata file targets the actual server resource format. */
final class PackPublisher {
    private final ArenaPlugin plugin;
    private final ExecutorService io=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("Arena-pack-io").factory());
    private HttpServer server;
    private volatile boolean closed;
    volatile String url="",sha1="";
    PackPublisher(ArenaPlugin plugin){this.plugin=plugin;}
    void start(){
        int[] format=format();
        if(format==null){plugin.getLogger().warning("Unknown resource pack format; configure resource-pack.versions for this version. HUD remains text-only.");return;}
        CompletableFuture.runAsync(()->{
            try{
                Path root=plugin.getDataFolder().toPath().resolve("hud-pack");Files.createDirectories(root);
                JsonObject previous;
                try(var in=Objects.requireNonNull(plugin.getResource("hud-pack-previous.json"))){previous=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();}
                try(var in=Objects.requireNonNull(plugin.getResource("hud-pack-files.txt"))){
                    for(String name:new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList()){
                        if(name.equals("pack.mcmeta"))continue;
                        if(name.startsWith("assets/minecraft/shaders/")&&!Bukkit.getMinecraftVersion().equals("1.21.11"))continue;
                        Path file=root.resolve(name).normalize();if(!file.startsWith(root))throw new IOException("Invalid pack entry");
                        boolean upgrade=false;
                        if(Files.isRegularFile(file)&&previous.has(name)){
                            String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
                            upgrade=previous.getAsJsonArray(name).asList().stream().anyMatch(value->value.getAsString().equals(digest));
                        }
                        if(!Files.exists(file)||upgrade){Files.createDirectories(file.getParent());try(var resource=Objects.requireNonNull(plugin.getResource("hud-pack/"+name))){Files.copy(resource,file,StandardCopyOption.REPLACE_EXISTING);}}
                    }
                }
                // Skip byte-identical retired assets when serving upgraded packs. Leave owner files untouched.
                com.google.gson.JsonObject retired;
                try(var in=Objects.requireNonNull(plugin.getResource("hud-pack-retired.json"))){
                    retired=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                }
                Path archive=plugin.getDataFolder().toPath().resolve("Arena-HUD-"+Bukkit.getMinecraftVersion()+".zip");
                publish(root, archive, retired, Bukkit.getMinecraftVersion(), format);
                byte[] data=Files.readAllBytes(archive);sha1=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
                if(plugin.getConfig().getBoolean("resource-pack.hosting.enabled")){
                    String advertised=plugin.getConfig().getString("resource-pack.hosting.public-url","").replaceAll("/+$","");
                    if(!advertised.matches("https?://.+"))throw new IOException("resource-pack.hosting.public-url must be a public HTTP(S) URL");
                    synchronized(this){
                    if(closed)return;
                    server=HttpServer.create(new InetSocketAddress(plugin.getConfig().getString("resource-pack.hosting.bind","0.0.0.0"),plugin.getConfig().getInt("resource-pack.hosting.port",8187)),0);
                    String route="/arena-"+sha1+".zip";
                    server.createContext(route,exchange->{
                        try{if(!exchange.getRequestURI().getPath().equals(route)||!exchange.getRequestMethod().equals("GET")){exchange.sendResponseHeaders(404,-1);return;}
                            exchange.getResponseHeaders().set("Content-Type","application/zip");exchange.getResponseHeaders().set("Cache-Control","public, max-age=31536000, immutable");exchange.sendResponseHeaders(200,data.length);exchange.getResponseBody().write(data);
                        }finally{exchange.close();}
                    });server.start();url=advertised+route;
                    }
                    if(plugin.isEnabled())Bukkit.getScheduler().runTask(plugin,()->Bukkit.getOnlinePlayers().forEach(plugin.hud::request));
                }
                plugin.getLogger().info("HUD resource pack: "+archive.getFileName()+" SHA-1 "+sha1);
            }catch(IOException|NoSuchAlgorithmException|JsonParseException|IllegalStateException e){plugin.getLogger().severe("HUD pack preparation failed: "+e.getMessage());}
        },io);
    }
    /** Identical inputs, including owner overrides, must publish the same content-addressed URL. */
    static void publish(Path root, Path archive, JsonObject retired, String gameVersion, int[] format)
            throws IOException, NoSuchAlgorithmException {
        var pack = new JsonObject();
        pack.addProperty("description", "Arena combat HUD");
        var version = new JsonArray();
        version.add(format[0]);
        version.add(format[1]);
        pack.add("min_format", version);
        pack.add("max_format", version.deepCopy());
        var metadata = new JsonObject();
        metadata.add("pack", pack);
        Path staged = Files.createTempFile(archive.toAbsolutePath().getParent(), "arena-hud-", ".tmp");
        try {
            try (var zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(staged)));
                 var paths = Files.walk(root)) {
                zip.putNextEntry(entry("pack.mcmeta"));
                zip.write(metadata.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                var digest = MessageDigest.getInstance("SHA-256");
                for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
                    if (Files.isSymbolicLink(path) || path.getFileName().toString().equals("pack.mcmeta")) continue;
                    String relative = root.relativize(path).toString().replace('\\','/');
                    if (retiredPath(relative) || (relative.startsWith("assets/minecraft/shaders/")
                            && !gameVersion.equals("1.21.11"))) continue;
                    if (retired.has(relative) && retired.get(relative).getAsString().equals(
                            HexFormat.of().formatHex(digest.digest(Files.readAllBytes(path))))) continue;
                    if (relative.equals("assets/gamefun/sounds.json")) {
                        // A shared sounds registry can contain unrelated owner entries.
                        var sounds = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                        sounds.keySet().removeIf(key -> key.startsWith("hoplite."));
                        if (sounds.size() == 0) continue;
                        zip.putNextEntry(entry(relative));
                        zip.write(sounds.toString().getBytes(StandardCharsets.UTF_8));
                    } else {
                        zip.putNextEntry(entry(relative));
                        Files.copy(path, zip);
                    }
                    zip.closeEntry();
                }
            }
            try {
                Files.move(staged, archive, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(staged, archive, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }
    static boolean retiredPath(String relative){
        return relative.startsWith("assets/gamefun/")&&relative.contains("/hoplite/");
    }
    int[] format(){
        var formats=plugin.getConfig().getConfigurationSection("resource-pack.versions");
        Object value=formats==null?null:formats.getValues(false).get(Bukkit.getMinecraftVersion().replace('.','_'));
        if(value instanceof List<?> list&&list.size()==2&&list.get(0)instanceof Number major&&list.get(1)instanceof Number minor)return new int[]{major.intValue(),minor.intValue()};
        try(InputStream in=Bukkit.getServer().getClass().getClassLoader().getResourceAsStream("version.json")){
            if(in==null)return null;
            JsonObject root=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
            if(!Bukkit.getMinecraftVersion().equals(root.get("id").getAsString()))return null;
            JsonObject versions=root.getAsJsonObject("pack_version");
            if(versions.has("resource_major"))return new int[]{versions.get("resource_major").getAsInt(),versions.get("resource_minor").getAsInt()};
            if(versions.has("resource"))return new int[]{versions.get("resource").getAsInt(),0};
        }catch(IOException|RuntimeException e){plugin.getLogger().fine("Native pack format unavailable: "+e.getMessage());}
        return null;
    }
    static ZipEntry entry(String name){ZipEntry e=new ZipEntry(name);e.setTime(0);return e;}
    synchronized void close(){closed=true;if(server!=null)server.stop(0);io.shutdown();}
}

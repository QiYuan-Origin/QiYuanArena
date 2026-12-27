package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class ArenaPlugin extends JavaPlugin {
    FilesConfig files; Text text; PlayerStates states; Parties parties; Maps maps; Games games; Menus menus; Input input; Hud hud; Hotbar hotbar; ArenaExpansion papi; PackPublisher packs; Audio audio; StudioSync studioSync;
    ArenaPlayerHeads playerHeads;
    Nicknames nicks;
    ArenaNameplates nameplates;
    ArenaTabList tabList;
    SpectatorInventory spectatorInventory;
    LobbyProfiles profiles; PlayerSettings settings; SlotMemory positions;
    ArenaServerList serverList;
    PvpEngine pvp; PvpMenu pvpMenu;
    RogueAbilities rogueAbilities;
    final PartyChat partyChat=new PartyChat(this);
    Loadouts loadouts; FreeKit freeKit; MatchFlow flow; ArenaLobby lobby;
    FlashCombat flash; FlashRuntime flashRuntime; Duels duels;
    final Map<String,String> itemNames=new HashMap<>();
    @Override public void onEnable(){
        String version=Bukkit.getMinecraftVersion();
        if(!supported(version))throw new IllegalStateException("Arena requires Minecraft 1.21.11 or later: "+version);
        files=new FilesConfig(this);files.load();text=new Text(this);states=new PlayerStates(this);parties=new Parties(this);maps=new Maps(this);BundledArenas.install(this);games=new Games(this);playerHeads=new ArenaPlayerHeads(this);menus=new Menus(this);input=new Input(this);hud=new Hud(this);
        hotbar=new Hotbar(this);audio=new Audio(this);
        serverList=new ArenaServerList(this);
        getServer().getPluginManager().registerEvents(serverList,this);
        flashRuntime=new FlashRuntime(this);flash=new FlashCombat(this);duels=new Duels(this);
        loadouts=new Loadouts(this);StudioKits.verify(this,files.studio);freeKit=new FreeKit(this);flow=new MatchFlow(this);lobby=new ArenaLobby(this);
        Bukkit.getScheduler().runTaskTimer(this,lobby::tickDynamicMenus,10L,10L);
        getServer().getPluginManager().registerEvents(duels,this);
        getServer().getPluginManager().registerEvents(new MeleeCollisionGuard(this),this);
        settings=new PlayerSettings(this);positions=new SlotMemory(this);
        spectatorInventory=new SpectatorInventory(this);
        getServer().getPluginManager().registerEvents(spectatorInventory,this);
        Bukkit.getScheduler().runTaskTimer(this,spectatorInventory::tick,1L,2L);
        nameplates=new ArenaNameplates(this);
        getServer().getPluginManager().registerEvents(nameplates,this);
        Bukkit.getScheduler().runTaskTimer(this,nameplates::tick,2L,2L);
        tabList=new ArenaTabList(this);
        getServer().getPluginManager().registerEvents(tabList,this);
        Bukkit.getScheduler().runTaskTimer(this,tabList::tick,1L,1L);
        nicks=new Nicknames(this);
        getServer().getPluginManager().registerEvents(nicks,this);
        var commands=new Commands(this);
        commands.register();
        ArenaBarrier.install(this);
        profiles=new LobbyProfiles(this);
        getServer().getPluginManager().registerEvents(profiles,this);
        Bukkit.getScheduler().runTaskTimer(this,profiles::tick,1L,1L);
        getServer().getPluginManager().registerEvents(new RoundReady.Guard(this),this);
        var events=new Events(this,commands);
        getServer().getPluginManager().registerEvents(events,this);
        flashRuntime.enable();
        pvpMenu=new PvpMenu(this);
        pvp=new PvpEngine(this);
        pvp.enable();
        rogueAbilities=new RogueAbilities(this);
        getServer().getPluginManager().registerEvents(rogueAbilities,this);
        getServer().getPluginManager().registerEvents(new BedWarsEvents(this),this);
        getServer().getPluginManager().registerEvents(new BedWarsItems(this),this);
        if(getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")){papi=new ArenaExpansion(this);papi.register();}
        try(var stream=getResource("item-names.properties")){
            if(stream!=null){var properties=new Properties();properties.load(new java.io.InputStreamReader(stream,java.nio.charset.StandardCharsets.UTF_8));properties.forEach((k,v)->itemNames.put(k.toString(),v.toString()));}
        }catch(java.io.IOException e){throw new IllegalStateException(e);}
        packs=new PackPublisher(this);packs.start();
        Bukkit.getScheduler().runTaskTimer(this,games::tick,20L,20L);
        Bukkit.getScheduler().runTaskTimer(this,()->{games.tickPreparation();flashRuntime.engine.tickFlashArrows();maps.fountain.tick();},1L,1L);
        Bukkit.getScheduler().runTaskTimer(this,()->Bukkit.getOnlinePlayers().forEach(p->{settings.visibility(p);events.feedLobby(p);hotbar.refresh(p);hud.refresh(p);}),20L,20L);
        Bukkit.getOnlinePlayers().forEach(settings::applySky);
        studioSync=new StudioSync(this);
        studioSync.refresh();
        nicks.start();
        for(Player p:Bukkit.getOnlinePlayers())if(states.pending(p.getUniqueId())){
            try{states.restore(p);}catch(RuntimeException e){getLogger().severe(e.toString());p.kick(text.parse("竞技场状态恢复失败，请联系管理员。原状态文件已保留。"));}
        }
    }
    static boolean supported(String version){
        String[] bits=version.split("[.-]");try{
            int major=Integer.parseInt(bits[0]);if(major>1)return true;
            int minor=Integer.parseInt(bits[1]),patch=bits.length>2?Integer.parseInt(bits[2]):0;
            return major==1&&(minor>21||minor==21&&patch>=11);
        }catch(NumberFormatException|ArrayIndexOutOfBoundsException e){return false;}
    }
    @Override public void onDisable(){
        if(spectatorInventory!=null)spectatorInventory.close();
        if(nicks!=null)nicks.close();
        if(tabList!=null)tabList.close();
        if(nameplates!=null)nameplates.close();
        if(playerHeads!=null)playerHeads.close();
        if(pvp!=null)pvp.close();
        if(hud!=null)for(Player p:Bukkit.getOnlinePlayers())hud.remove(p);
        if(loadouts!=null)for(Player p:Bukkit.getOnlinePlayers())loadouts.clearCursor(p);
        if(menus!=null)for(Player p:Bukkit.getOnlinePlayers())menus.clearAdminCursor(p);
        if(profiles!=null)profiles.close();
        if(hotbar!=null)hotbar.close();
        if(packs!=null)packs.close();
        if(games!=null)games.close();
        if(flashRuntime!=null)flashRuntime.close();
        if(duels!=null)duels.close();
        if(maps!=null){for(UUID id:new HashSet<>(maps.editors.keySet())){Player p=Bukkit.getPlayer(id);if(p!=null){try{maps.exit(p);}catch(RuntimeException e){getLogger().severe(e.toString());}}}maps.close();}
        if(settings!=null)Bukkit.getOnlinePlayers().forEach(settings::clear);
        if(papi!=null)papi.unregister();
    }
}

package cn.qiyuan.arena;

import java.util.*;
import java.util.regex.Pattern;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.scoreboard.*;

final class Hud {
    // The textured sidebar has a fixed width. Keep full roster descriptions
    // for announcements, with short coloured team labels for mixed battles.
    static String sidebarTeam(Room room,int team) {
        return room.monsters!=null ? Room.teamName(team) : FreeForAll.winner(room,team);
    }

    static int displayCapacity(Room room,int team){
        return room.displayCapacity(team);
    }
    static final UUID PACK_ID=UUID.fromString("ecb734ec-277d-434c-824e-edbdf459c4c0");
    private static final Pattern VARIABLE=Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");
    private static final Set<String> BOSS_VARIABLES=Set.of("mode","state","time","prepare","round","team","alive","team_size","kills","ready","players");
    private static final Map<String,Set<String>> TEXT_VARIABLES=Map.ofEntries(
            Map.entry("title",Set.of()),Map.entry("footer",Set.of()),
            Map.entry("lobby",Set.of("player","kills","deaths","kd")),Map.entry("top",BOSS_VARIABLES),
            Map.entry("top-waiting",BOSS_VARIABLES),Map.entry("top-bedwars",bossVariables("bed","life")),
            Map.entry("top-bedwars-spectator",bossVariables("red","blue")),
            Map.entry("top-rogue-draft",bossVariables("pool")),Map.entry("top-kakeng",bossVariables("size")),
            Map.entry("rogue-choosing",Set.of()),Map.entry("rogue-wins",Set.of("wins","target")));
    private static Set<String> bossVariables(String... fields){
        var variables=new HashSet<>(BOSS_VARIABLES);
        Collections.addAll(variables,fields);
        return Set.copyOf(variables);
    }
    private static final Map<String,Set<String>> SIDEBAR_VARIABLES=Map.of("map",Set.of("map"),"state",Set.of("state"),
            "team",Set.of("color","team","value"),"ready",Set.of("ready","players"),"prepare",Set.of("time","prepare"),"round",Set.of("round","time"));
    record Display(Scoreboard previous,Scoreboard board,Objective objective) { }
    private final ArenaPlugin plugin;
    private final Map<UUID,BossBar> bars=new HashMap<>();
    private final Map<UUID,BossBar> performanceBars=new HashMap<>();
    private final NamespacedKey performanceKey;
    private final Map<UUID,Display> displays=new HashMap<>();
    final Set<UUID> loaded=new HashSet<>();
    final Map<Integer,Integer> advances=new HashMap<>();
    Hud(ArenaPlugin plugin){
        this.plugin=plugin;
        performanceKey=new NamespacedKey(plugin,"settings.tabtps");
        try(var in=Objects.requireNonNull(plugin.getResource("font-widths.properties"))){var props=new Properties();props.load(in);props.forEach((k,v)->advances.put(Integer.parseInt(k.toString(),16),Integer.parseInt(v.toString())));}
        catch(java.io.IOException e){throw new IllegalStateException(e);}
    }
    void request(Player p){
        if(!plugin.getConfig().getBoolean("resource-pack.enabled"))return;
        String url=plugin.getConfig().getString("resource-pack.url","");
        String hash=plugin.getConfig().getString("resource-pack.sha1","");
        boolean built=plugin.packs!=null&&!plugin.packs.url.isBlank();
        if(built){url=plugin.packs.url;hash=plugin.packs.sha1;}
        if(url.isBlank())return;
        if(!hash.matches("[a-fA-F0-9]{40}")){plugin.getLogger().warning("resource-pack.sha1 must contain the published pack SHA-1");return;}
        // Never send a known-incompatible pack to a future version. Owners can provide a version-specific mapping.
        String version=Bukkit.getMinecraftVersion();
        var formats=plugin.getConfig().getConfigurationSection("resource-pack.versions");
        if(!built&&(formats==null||!formats.getValues(false).containsKey(version.replace('.','_'))))return;
        loaded.remove(p.getUniqueId());MapPreviews.refresh(p,false);
        plugin.audio.packRequested(p);
        p.setResourcePack(PACK_ID,url,HexFormat.of().parseHex(hash),plugin.text.parse(plugin.text.message("pack-prompt")),plugin.getConfig().getBoolean("resource-pack.required"));
    }
    void status(PlayerResourcePackStatusEvent e){
        if(!PACK_ID.equals(e.getID()))return;
        if(e.getStatus()==PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED){loaded.add(e.getPlayer().getUniqueId());MapPreviews.refresh(e.getPlayer(),true);refresh(e.getPlayer());plugin.audio.packFinished(e.getPlayer());}
        else if(e.getStatus()!=PlayerResourcePackStatusEvent.Status.ACCEPTED&&e.getStatus()!=PlayerResourcePackStatusEvent.Status.DOWNLOADED){loaded.remove(e.getPlayer().getUniqueId());MapPreviews.refresh(e.getPlayer(),false);plugin.audio.packFinished(e.getPlayer());plugin.text.send(e.getPlayer(),"pack-fallback");}
    }
    Component glyph(char c){return Component.text(String.valueOf(c),NamedTextColor.WHITE).font(Key.key(plugin.getConfig().getString("hud.font","arena:hud"))).shadowColor(ShadowColor.none());}
    Component spacing(int amount){
        if(amount>=0)return glyphString("\ue20f".repeat(amount));
        int n=-amount;StringBuilder s=new StringBuilder();while(n>0){int bit=Math.min(8,31-Integer.numberOfLeadingZeros(n));s.append((char)(0xe200+bit));n-=1<<bit;}return glyphString(s.toString());
    }
    Component glyphString(String s){return Component.text(s,NamedTextColor.WHITE).font(Key.key(plugin.getConfig().getString("hud.font","arena:hud"))).shadowColor(ShadowColor.none());}
    Component panel(char background,Component text,boolean textured){
        if(!textured)return text;
        int width=width(text);
        // All lines keep the same advance, so the client's right-aligned sidebar cannot stagger backgrounds.
        return glyph(background).append(spacing(-121)).append(textFont(text)).append(spacing(Math.max(0,121-width)));
    }
    Component textFont(Component text){
        return textFont(text,Key.key(plugin.getConfig().getString("hud.text-font","arena:text")));
    }
    static String configuredText(ConfigurationSection overrides,ConfigurationSection defaults,String path,String fallback){
        if(overrides!=null&&overrides.isString(path))return overrides.getString(path,fallback);
        return defaults==null?fallback:defaults.getString(path,fallback);
    }
    static List<String> configuredLines(ConfigurationSection overrides,ConfigurationSection defaults,String path){
        if(overrides!=null&&overrides.isList(path))return overrides.getStringList(path);
        return defaults==null?List.of():defaults.getStringList(path);
    }
    private String text(String path,String fallback){return configuredText(plugin.files.studio,plugin.getConfig(),path,fallback);}
    private List<String> lines(String path){return configuredLines(plugin.files.studio,plugin.getConfig(),path);}
    static void validateStudio(ConfigurationSection config){
        if(!config.contains("hud"))return;
        var hud=config.getConfigurationSection("hud");
        if(hud==null)throw new IllegalArgumentException("无效的记分板与 Boss 栏配置");
        for(String key:hud.getKeys(false)){
            if(key.equals("spacious")){
                if(!hud.isBoolean(key))throw new IllegalArgumentException("记分板自动留白必须为开关");
            }else if(key.equals("scoreboard")){
                var scoreboard=hud.getConfigurationSection(key);
                if(scoreboard==null)throw new IllegalArgumentException("无效的记分板文字配置");
                for(String field:scoreboard.getKeys(false))validateText(scoreboard.get(field),SIDEBAR_VARIABLES.get(field),field);
            }else if(key.equals("lobby")){
                var lines=hud.getList(key);
                if(lines==null||lines.isEmpty()||lines.size()>14)throw new IllegalArgumentException("大厅记分板内容可写 1 至 14 行");
                for(Object line:lines)validateText(line,TEXT_VARIABLES.get(key),key);
            }else validateText(hud.get(key),TEXT_VARIABLES.get(key),key);
        }
    }
    private static void validateText(Object value,Set<String> variables,String key){
        if(variables==null||!(value instanceof String text))
            throw new IllegalArgumentException("无效的记分板或 Boss 栏文字："+key);
        boolean multiline=SIDEBAR_VARIABLES.containsKey(key)||key.equals("footer");
        List<String> parts=multiline?splitRows(text):List.of(text);
        if(parts.size()>15||parts.stream().anyMatch(part->part.length()>256||part.chars().anyMatch(ch->ch<32)))
            throw new IllegalArgumentException("无效的记分板或 Boss 栏文字："+key);
        String remaining=VARIABLE.matcher(text).replaceAll(match->variables.contains(match.group(1))?"":match.group());
        if(remaining.indexOf('{')>=0||remaining.indexOf('}')>=0)
            throw new IllegalArgumentException("记分板或 Boss 栏使用了不支持的变量："+key);
    }
    static Component textFont(Component text,Key defaultFont){
        // Assign defaults only to unstyled nodes: explicit icon fonts must survive.
        Component result=text;
        if(text.style().font()==null)result=result.font(defaultFont);
        return result.children(text.children().stream().map(child->textFont(child,defaultFont)).toList());
    }
    Display display(Player p){
        return displays.computeIfAbsent(p.getUniqueId(),key->{
            Scoreboard board=Objects.requireNonNull(Bukkit.getScoreboardManager()).getNewScoreboard();
            Objective objective=board.registerNewObjective("arena",Criteria.DUMMY,Component.text("Arena"));objective.setDisplaySlot(DisplaySlot.SIDEBAR);objective.numberFormat(NumberFormat.blank());

            Display d=new Display(p.getScoreboard(),board,objective);p.setScoreboard(board);return d;
        });
    }
    static List<String> splitRows(String value){
        return Arrays.asList(value.replace("\r\n","\n").replace('\r','\n').replace("\\n","\n").split("\n",-1));
    }
    static boolean spacious(ConfigurationSection studio,ConfigurationSection defaults){
        return studio!=null&&studio.isBoolean("hud.spacious")?studio.getBoolean("hud.spacious")
                :defaults==null||defaults.getBoolean("hud.spacious",true);
    }
    private boolean spacious(){return spacious(plugin.files.studio,plugin.getConfig());}

    record Block(char background,char icon,String value){}
    record Row(char background,char icon,String value){}
    private static final char BODY='\ue101',FOOT='\ue105',HEAD='\ue104',DIVIDER='\ue102';
    /** Explicit line breaks belong to the field. Automatic padding only separates fields. */
    static List<Row> layout(List<Block> fields,boolean spacious){
        var groups=new ArrayList<ArrayList<String>>();
        int used=0;
        for(var block:fields){
            var parts=new ArrayList<>(splitRows(block.value()));
            groups.add(parts);used+=parts.size();
        }
        // Never sacrifice a team's score or the footer for optional whitespace.
        for(int i=groups.size()-1;i>=0&&used>15;i--){
            var g=groups.get(i);
            for(int n=g.size()-1;n>=0&&used>15;n--)if(g.get(n).isBlank()){g.remove(n);used--;}
        }
        for(int i=groups.size()-1;i>=0&&used>15;i--){
            var g=groups.get(i);
            while(used>15&&g.size()>1){
                String last=g.removeLast();
                g.set(g.size()-1,g.getLast()+" "+last);used--;
            }
        }
        var gaps=new LinkedHashSet<Integer>();
        if(spacious&&used<15){
            int size=groups.size();
            var order=new LinkedHashSet<>(List.of(0,2,size-2,size-1,1));
            for(int i=0;i<size;i++)order.add(i);
            for(int i:order){
                if(used+gaps.size()>=15)break;
                if(i<0||i>=size||groups.get(i).isEmpty()||groups.get(i).getFirst().isBlank())continue;
                if(i==0||!groups.get(i-1).isEmpty()&&!groups.get(i-1).getLast().isBlank())gaps.add(i);
            }
        }
        List<Row> rows=new ArrayList<>(15);
        for(int i=0;i<fields.size();i++){
            var block=fields.get(i);
            if(gaps.contains(i))rows.add(new Row(BODY,(char)0,""));
            var g=groups.get(i);
            char icon=block.icon();
            for(int n=0;n<g.size()&&rows.size()<15;n++){
                String value=g.get(n);
                char background=block.background();
                if(background==HEAD&&n>0||background==FOOT&&n!=g.size()-1)background=BODY;
                char symbol=value.isBlank()?0:icon;
                rows.add(new Row(background,symbol,value));
                if(symbol!=0)icon=0;
            }
        }
        return rows;
    }
    private void render(Player p,List<Block> blocks,boolean textured){
        Display d=display(p);
        var rows=layout(blocks,textured&&spacious());
        var lines=new ArrayList<Component>(rows.size());
        for(Row row:rows){
            if(row.background()==DIVIDER){
                lines.add(textured?glyph(DIVIDER):Component.text("────────────",NamedTextColor.GRAY));
                continue;
            }
            Component content=plugin.text.parse(row.value());
            if(textured&&row.icon()!=0)content=glyph(row.icon()).append(Component.space()).append(content);
            lines.add(panel(row.background(),content,textured));
        }
        d.objective().displayName(panel('\ue100',plugin.text.parse(text("hud.title","")),textured));
        for(int i=0;i<15;i++){
            String entry="line-"+i;if(i>=lines.size()){d.board().resetScores(entry);continue;}
            Score score=d.objective().getScore(entry);score.setScore(lines.size()-i);score.customName(lines.get(i));
        }
    }
    static String kd(int kills,int deaths){
        return String.format(Locale.ROOT,"%.2f",(double)kills/Math.max(1,deaths));
    }
    int count(Player p,String stat){
        return p.getPersistentDataContainer().getOrDefault(new NamespacedKey(plugin,"pvp-"+stat),
                org.bukkit.persistence.PersistentDataType.INTEGER,0);
    }
    private void increment(Player p,String stat){
        if(p!=null)p.getPersistentDataContainer().set(new NamespacedKey(plugin,"pvp-"+stat),
                org.bukkit.persistence.PersistentDataType.INTEGER,count(p,stat)+1);
    }
    void recordDeath(Player victim,Player killer){
        increment(victim,"deaths");
        if(killer!=null&&killer!=victim)increment(killer,"kills");
    }
    void recordResult(Player player,String result){increment(player,result);}
    private boolean wantsPerformance(Player player){
        return player.getPersistentDataContainer().getOrDefault(performanceKey,org.bukkit.persistence.PersistentDataType.BYTE,
                (byte)(plugin.getConfig().getBoolean("hud.tabtps.default-on",false)?1:0))!=0;
    }

    void tabTps(Player player,Boolean enabled){
        boolean show=enabled==null?!wantsPerformance(player):enabled;
        player.getPersistentDataContainer().set(performanceKey,org.bukkit.persistence.PersistentDataType.BYTE,(byte)(show?1:0));
        refreshPerformance(player);
        plugin.text.send(player,!show?"tabtps-disabled":performanceBars.containsKey(player.getUniqueId())?"tabtps-enabled":"tabtps-hidden");
    }

    static Map<String,String> performanceValues(double tps,double mspt,int ping){
        return Map.of("tps",!Double.isFinite(tps)||tps<0?"&7—":
                        (tps>=19?"&a":tps>=16?"&e":"&c")+String.format(Locale.ROOT,"%.2f",Math.min(20,tps)),
                "mspt",!Double.isFinite(mspt)||mspt<0?"&7—":
                        (mspt<=40?"&a":mspt<=50?"&e":"&c")+String.format(Locale.ROOT,"%.2f",mspt),
                "ping",ping<0?"&7—":(ping<80?"&a":ping<150?"&e":"&c")+ping);
    }

    private void hidePerformance(Player p){
        BossBar bar=performanceBars.remove(p.getUniqueId());
        if(bar!=null)p.hideBossBar(bar);
    }

    // The existing once-per-second refresh runs in the lobby, while spectating and during matches.
    private void refreshPerformance(Player p){
        if(!plugin.getConfig().getBoolean("hud.enabled",true)||!wantsPerformance(p)||!p.hasPermission("arena.tabtps")
                ||!PlayerSettings.visible(plugin.settings.value(p,"boss"),plugin.games.room(p)!=null)){
            hidePerformance(p);
            return;
        }
        double tps=Bukkit.getServer().getTPS()[0];
        double mspt=Bukkit.getServer().getAverageTickTime();
        Component label=plugin.text.render(plugin.getConfig().getString("hud.tabtps.text","TPS {tps}  MSPT {mspt}  Ping {ping} ms"),
                performanceValues(tps,mspt,p.getPing()));
        float progress=Double.isFinite(tps)?(float)Math.clamp(tps/20.0,0,1):0;
        BossBar.Color color=tps>=19?BossBar.Color.GREEN:tps>=16?BossBar.Color.YELLOW:BossBar.Color.RED;
        BossBar current=performanceBars.get(p.getUniqueId());
        if(current==null){
            current=BossBar.bossBar(label,progress,color,BossBar.Overlay.PROGRESS);
            performanceBars.put(p.getUniqueId(),current);
            p.showBossBar(current);
        }else current.name(label).progress(progress).color(color);
    }

    void refresh(Player p){
        if(!plugin.getConfig().getBoolean("hud.enabled",true)){remove(p);return;}
        refreshPerformance(p);
        if(plugin.games.room(p)!=null)return;
        World world=plugin.games.lobbySpawn().getWorld();
        if(!plugin.settings.sidebar(p,false)||p.getWorld()!=world||plugin.maps.editors.containsKey(p.getUniqueId())){hideBoard(p);hideBar(p);return;}
        boolean textured=loaded.contains(p.getUniqueId());
        int kills=count(p,"kills"),deaths=count(p,"deaths");
        var values=Map.<String,Object>of("player",Nicknames.name(p),"kills",kills,"deaths",deaths,"kd",kd(kills,deaths));
        var lines=new ArrayList<Block>();
        for(String line:lines("hud.lobby"))lines.add(new Block(BODY,(char)0,plugin.text.fill(line,values)));
        lines.add(footer());render(p,lines,textured);hideBar(p);
    }
    private Block footer(){
        return new Block(FOOT,plugin.getConfig().getBoolean("hud.footer-logo",true)?'\ue12a':0,text("hud.footer","&fQiYuanArena"));
    }
    int width(Component component){
        String plain=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(component);
        int width=0;
        for(int code:plain.codePoints().toArray()){
            if(code==0xe12a){width+=12;continue;}
            if(code>=0xe120&&code<=0xe129){width+=code==0xe121||code==0xe124?10:11;continue;}
            if(code==0x20){width+=4;continue;}
            String key=Integer.toHexString(code);
            if(plugin.getConfig().contains("hud.text-advances."+key)){width+=plugin.getConfig().getInt("hud.text-advances."+key);continue;}
            width+=advances.getOrDefault(code,code>255?9:6);
        }
        return width;
    }
    record BedSide(String bed,String life){
        String value(){return bed+" "+life;}
    }
    record BedHud(BedSide red,BedSide blue){
        BedSide side(int team){return team==0?red:blue;}
        String bossKey(int viewerTeam,Map<String,Object> values){
            if(viewerTeam<0){
                values.put("red",red.value());values.put("blue",blue.value());
                return "hud.top-bedwars-spectator";
            }
            BedSide own=side(viewerTeam);
            values.put("bed",own.bed());values.put("life",own.life());
            return "hud.top-bedwars";
        }
    }
    static BedHud bedHud(Room room,ConfigurationSection config){
        if(!BedWars.active(room)||room.preparing()
                ||room.state!=Room.State.PLAYING&&room.state!=Room.State.RESETTING)return null;
        return new BedHud(bedSide(room,config,0),bedSide(room,config,1));
    }
    private static BedSide bedSide(Room room,ConfigurationSection config,int team){
        String bed=BedWars.bedAlive(room,team)?config.getString("hud.bedwars.intact","&a有床")
                :config.getString("hud.bedwars.broken","&c床破");
        for(var member:room.members.entrySet()){
            if(member.getValue()!=team)continue;
            UUID id=member.getKey();
            if(room.alive.contains(id))return new BedSide(bed,config.getString("hud.bedwars.alive","&f存活"));
            // A respawn already earned before the bed broke is still valid.
            Integer seconds=room.respawns.get(id);
            if(seconds==null)return new BedSide(bed,config.getString("hud.bedwars.eliminated","&7已淘汰"));
            if(room.state==Room.State.RESETTING)return new BedSide(bed,config.getString("hud.bedwars.pending","&7回合结束"));
            if(seconds<=0)return new BedSide(bed,config.getString("hud.bedwars.returning","&e复活中"));
            return new BedSide(bed,config.getString("hud.bedwars.respawn","&e复活 {seconds}s").replace("{seconds}",seconds.toString()));
        }
        return new BedSide(bed,config.getString("hud.bedwars.departed","&7已离场"));
    }
    /** The pit has no map template. Its frozen dimensions are its player-facing map name. */
    static String sidebarMap(Room room){
        if(PitMap.active(room)&&room.pit!=null)return room.pit.label().replace(" ","");
        var generated=OverworldMap.parse(room.map);
        return generated==null?room.map.toUpperCase(Locale.ROOT)
                :generated.size()+"×"+generated.size()+" "+generated.surfaceTitle()+(generated.flat()?"地板":"");
    }
    static String matchTop(Room room,Map<String,Object> values){
        if(room.preparing()||room.state!=Room.State.PLAYING&&room.state!=Room.State.RESETTING)return "hud.top-waiting";
        if(Loadouts.ROGUE.equals(room.matchKey)){
            values.put("pool",room.draftPool.label());
            return "hud.top-rogue-draft";
        }
        if(PitMap.active(room)&&room.pit!=null){
            values.put("size",room.pit.label());
            return "hud.top-kakeng";
        }
        return "hud.top";
    }
    static Map<String,Integer> rogueWins(Room room,int team){
        return Map.of("wins",room.wins.getOrDefault(team,0),"target",room.roundsToWin);
    }
    void update(Room room){
        boolean preparing=room.preparing();
        BedHud beds=bedHud(room,plugin.getConfig());
        boolean rogue=Loadouts.ROGUE.equals(room.matchKey);
        String state=preparing?"即将开始":rogue&&room.rogue!=null&&room.rogue.choosing()?
                text("hud.rogue-choosing","选择升级"):room.stateName();
        int ready=preparing?room.preparation.readyCount():room.ready.size();
        int players=preparing?room.preparation.humanCount():room.members.size();
        for(UUID id:plugin.games.participants(room)){
            Player p=Bukkit.getPlayer(id);if(p==null)continue;
            boolean textured=loaded.contains(id);
            if(!plugin.getConfig().getBoolean("hud.enabled",true)){remove(p);continue;}
            if(!plugin.settings.sidebar(p,true))hideBoard(p);
            else{

            var lines=new ArrayList<Block>();
            String map=sidebarMap(room);
            lines.add(new Block(HEAD,(char)0,line("map",Map.of("map",map))));
            lines.add(new Block(BODY,(char)0,line("state",Map.of("state",state))));
            boolean manual=plugin.files.studio!=null&&plugin.files.studio.isBoolean("hud.spacious")&&!spacious();
            if(!manual&&(!textured||!spacious()))lines.add(new Block(DIVIDER,(char)0,"────────────"));
            for(int t=0;t<room.teams;t++){
                int team=t;long count=room.state==Room.State.PLAYING?room.alive.stream().filter(pid->Objects.equals(room.members.get(pid),team)).count():room.members.values().stream().filter(v->v==team).count();
                if(room.monsterWave!=null)count+=room.monsterWave.remaining(team);
                else if(room.monsters!=null)count+=room.monsters.side(team==0).total();
                String value=beds!=null?beds.side(t).value():
                        rogue&&(room.state==Room.State.PLAYING||room.state==Room.State.RESETTING)?
                                plugin.text.fill(text("hud.rogue-wins","{wins}/{target} 胜"),rogueWins(room,t)):
                        room.mode==Room.Mode.SCORE&&room.state==Room.State.PLAYING?room.points.getOrDefault(t,0)+" / "+room.goal:count+" / "+displayCapacity(room,t);
                if(room.ffa()&&!room.members.containsValue(t))continue;
                String content=line("team",Map.of("color",Room.color(t),"team",sidebarTeam(room,t),"value",value));
                lines.add(new Block(BODY,t<4?(char)(0xe126+t):'\ue125',content));
            }
            String last=preparing?line("prepare",Map.of("time",room.prepareSeconds(),"prepare",room.prepareSeconds())):
                    room.waiting()?line("ready",Map.of("ready",ready,"players",players)):
                    line("round",Map.of("round",room.round,"time",room.elapsed()));
            lines.add(new Block(BODY,(char)0,last));
            lines.add(footer());
            render(p,lines,textured);
            }
            if(!plugin.settings.boss(p)){hideBar(p);continue;}
            BossBar top=bars.computeIfAbsent(id,key->BossBar.bossBar(Component.empty(),1,BossBar.Color.YELLOW,BossBar.Overlay.PROGRESS));
            int seconds=room.state==Room.State.COUNTDOWN?room.countdown:room.time;
            String time=preparing?Integer.toString(room.prepareSeconds()):
                    String.format(Locale.ROOT,"%02d:%02d",Math.max(0,seconds)/60,Math.max(0,seconds)%60);
            int viewerTeam=room.members.getOrDefault(id,-1);
            long alive=room.alive.stream().filter(pid->Objects.equals(room.members.get(pid),viewerTeam)).count();
            if(viewerTeam>=0&&room.monsterWave!=null)alive+=room.monsterWave.remaining(viewerTeam);
            Map<String,Object> topValues=new HashMap<>();
            topValues.put("mode",room.modeName());topValues.put("state",state);topValues.put("time",time);topValues.put("prepare",room.prepareSeconds());topValues.put("round",room.round);topValues.put("team",viewerTeam<0?"&f观战":Room.color(viewerTeam)+FreeForAll.winner(room,viewerTeam));topValues.put("alive",alive);topValues.put("team_size",viewerTeam<0?room.teamSize:displayCapacity(room,viewerTeam));topValues.put("kills",room.kills.getOrDefault(id,0));topValues.put("ready",ready);topValues.put("players",players);
            String topKey=beds!=null?beds.bossKey(viewerTeam,topValues):matchTop(room,topValues);
            Component text=plugin.text.render(text(topKey,""),topValues);
            if(textured){
                Component content=glyph('\ue121').append(Component.text(" ").font(Key.key(plugin.getConfig().getString("hud.text-font","arena:text")))) .append(textFont(text));
                int contentWidth=width(content),segments=Math.max(20,(contentWidth+23)/8),barWidth=(segments+2)*8;
                Component bar=glyph('\ue110').append(spacing(-1));
                for(int i=0;i<segments;i++)bar=bar.append(glyph('\ue111')).append(spacing(-1));
                bar=bar.append(glyph('\ue112')).append(spacing(-1));
                int inset=(barWidth-contentWidth)/2;
                text=bar.append(spacing(-barWidth+inset)).append(content).append(spacing(barWidth-inset-contentWidth));
            }
            top.name(text);top.progress(room.state==Room.State.PLAYING?Math.clamp((float)room.time/room.duration(),0,1):1);p.showBossBar(top);
        }
    }
    private String line(String key,Map<String,?> values){return plugin.text.fill(text("hud.scoreboard."+key,""),values);}
    void remove(Player p){hideBar(p);hideBoard(p);hidePerformance(p);}
    private void hideBar(Player p){BossBar top=bars.remove(p.getUniqueId());if(top!=null)p.hideBossBar(top);}
    private void hideBoard(Player p){Display d=displays.remove(p.getUniqueId());if(d==null)return;if(p.getScoreboard()==d.board())p.setScoreboard(d.previous());}
}

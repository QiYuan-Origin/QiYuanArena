package cn.qiyuan.arena;

import java.util.*;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

final class Room {
    enum State { WAITING, COUNTDOWN, COPYING, PLAYING, RESETTING }
    enum Mode { ELIMINATION, SCORE }
    enum Duel {
        CUSTOM("自定义竞技场"), SWORD("剑斗"), FLASH("闪光决斗");
        final String title;
        Duel(String title) { this.title = title; }
    }
    final String id;
    UUID host;
    final boolean privateRoom;
    final LinkedHashMap<UUID,Integer> members = new LinkedHashMap<>();
    final Set<UUID> ready = new HashSet<>(), alive = new HashSet<>(), spectators = new HashSet<>(), invited = new HashSet<>(), exited = new HashSet<>();
    final Map<Integer,Integer> points = new HashMap<>(), wins = new HashMap<>();
    final Map<UUID,Long> protection = new HashMap<>();
    final Map<UUID,Integer> respawns = new HashMap<>();
    final Set<Integer> brokenBeds = new HashSet<>();
    final Set<org.bukkit.util.BlockVector> bedBlocks = new HashSet<>();
    void resetRoundLives(){
        alive.clear();respawns.clear();protection.clear();foodless.clear();
        brokenBeds.clear();bedBlocks.clear();
    }
    void removeLife(UUID id){
        alive.remove(id);respawns.remove(id);protection.remove(id);foodless.remove(id);
    }
    void startLife(UUID id,long nowMillis,int protectionSeconds){
        respawns.remove(id);
        // A later forfeit should report this life, not the last death's zero health.
        roundStats.remove(id);
        alive.add(id);
        protection.put(id,nowMillis+1000L*Math.max(0,protectionSeconds));
    }
    final Map<UUID,Integer> kills = new HashMap<>();
    List<RoundBriefing.Fighter> roundFighters=List.of();
    final Map<UUID,RoundBriefing.Stats> roundStats=new HashMap<>();
    // One entry per competitor, consumed once at match end or on forfeiting.
    // A round win, a respawn or a spectator leaving must never change this ledger.
    final Map<UUID,Integer> pendingResults=new HashMap<>();
    void startResults(){
        if(round!=1)return;
        pendingResults.clear();
        if(new HashSet<>(members.values()).size()<2)return;
        pendingResults.putAll(members);
    }
    boolean countsCareerCombat(){return MatchFlow.countsCareerCombat(matchMode);}
    void finishResults(OptionalInt winner,java.util.function.BiConsumer<UUID,String> record){
        var players=Map.copyOf(pendingResults);
        pendingResults.clear();
        players.forEach((id,team)->record.accept(id,winner.isEmpty()?"draws":team==winner.getAsInt()?"wins":"losses"));
    }
    final Map<Integer,List<Double>> matchSpawns = new HashMap<>();
    final Map<UUID,List<Double>> overworldSpawns = new HashMap<>();
    long overworldSeed;
    State state = State.WAITING;
    int announcedGeneration=-1;
    int reportedEndGeneration=-1;
    RoundReady preparation;
    boolean preparing(){return state==State.PLAYING&&preparation!=null;}
    int prepareSeconds(){return preparing()?preparation.seconds():0;}
    Mode mode = Mode.ELIMINATION;
    Duel duel = Duel.CUSTOM;
    // Negative mode = legacy/custom room. Managed matches use the same world and recovery lifecycle.
    int matchMode = -1;
    // Frozen when the invitation is accepted. Never read another match's chosen options.
    PitMap pit;
    RogueCards.Pool draftPool = RogueCards.Pool.FULL;
    RogueDraft rogue;
    boolean duo;
    // Keep tickets in their FIFO positions until the first round has admitted both sides.
    boolean queueAdmissionPending;
    FlashMonsterPlan monsters;
    FlashMonsterWave monsterWave;
    AdminKitDraft.Pool queuePool=AdminKitDraft.Pool.DEFAULT;
    boolean needsLargeArena(){return teamFight();}
    // Frozen at admission. Arena map rotation and configuration reloads must not replace it.
    PvpRules pvp=PvpRules.defaults();
    // Frozen when MatchFlow admits the match. A null override means use the Kit default.
    Boolean healthDisplayOverride;
    Boolean healthDisplayEnabled;
    PartySplit partySplit;
    String matchKey = "", matchTitle = "";
    boolean anyMap;
    boolean openingSplash=true;
    Boolean flashLarge;
    boolean individualFree;
    final Map<UUID,ItemStack[]> playerKits = new HashMap<>();
    // One snapshot of each player's issued kit per round, independent of later inventory changes.
    final Set<UUID> foodless = new HashSet<>();
    String flashLoadout = "standard";
    FlashKits.Supply flashSupply;
    static final int MAX_SECONDS=30*60;
    private long startedNanos;
    static int limit(int seconds){return Math.clamp(seconds,10,MAX_SECONDS);}
    int duration(){return limit(mode==Mode.ELIMINATION?roundSeconds:scoreSeconds);}
    void startClock(long now){
        startedNanos=now;time=0;
    }
    boolean updateClock(long now){
        time=(int)Math.clamp((now-startedNanos)/1_000_000_000L,0L,duration());
        return time>=duration();
    }
    String elapsed(){return String.format(Locale.ROOT,"%02d:%02d",time/60,time%60);}
    int teams, teamSize, roundsToWin, roundSeconds, goal, scoreSeconds, countdown, time, round, generation;
    boolean build, friendlyFire, allowSpectators, settling;
    boolean pearlBounce;
    String map = "", kit = "", preset = "";
    ItemStack[] customKit;
    ItemStack[] matchKit;
    World world;
    Room(String id, UUID host, boolean privateRoom, ArenaPlugin plugin) {
        this(id,host,privateRoom,plugin.getConfig());
    }
    Room(String id, UUID host, boolean privateRoom, org.bukkit.configuration.ConfigurationSection c) {
        this.id = id; this.host = host; this.privateRoom = privateRoom;
        teams = c.getInt("defaults.teams", 2); teamSize = c.getInt("defaults.team-size", 1);
        roundsToWin = c.getInt("defaults.rounds-to-win",3); roundSeconds = limit(c.getInt("defaults.round-seconds",MAX_SECONDS));
        goal = c.getInt("defaults.score-goal",20); scoreSeconds = limit(c.getInt("defaults.score-seconds",MAX_SECONDS));
        build = c.getBoolean("defaults.build"); friendlyFire = c.getBoolean("defaults.friendly-fire");
        pearlBounce = c.getBoolean("duels.barrier.pearl-bounce", true);
        allowSpectators = !privateRoom;
    }
    boolean placingAllowed(){return matchMode>=0?pvp.placing():build;}
    boolean miningAllowed(){return matchMode>=0?pvp.mining():build;}
    boolean editable(ArenaBounds bounds,org.bukkit.block.Block block){
        return block.getWorld()==world&&(matchMode>=0?bounds.pvpEditable(block):build&&bounds.editable(block));
    }
    boolean editable(ArenaBounds bounds,int x,int y,int z){
        return matchMode>=0?bounds.pvpEditable(x,y,z):build&&bounds.editable(x,y,z);
    }
    boolean teamFight(){return MatchFlow.teamFight(matchMode,duo);}
    boolean ffa(){return partySplit!=null&&partySplit.ffa();}
    /** Monsters do not occupy player slots. Their opponents all join the first team. */
    int capacity(){
        if(monsters!=null)return teamSize;
        return partySplit==null?teams*teamSize:partySplit.roster().size();
    }
    int memberCapacity(int team){
        if(monsters!=null)return team==0?teamSize:0;
        return partySplit==null?teamSize:partySplit.size(team);
    }
    int teamCapacity(int team){
        return memberCapacity(team);
    }
    /** Display capacity including the frozen monster roster on each side. */
    int displayCapacity(int team){
        int members=memberCapacity(team);
        if(monsters==null)return members;
        return members+(team==0?monsters.side(true).total():team==1?monsters.side(false).total():0);
    }
    boolean waiting() { return state == State.WAITING || state == State.COUNTDOWN; }
    String modeName() {
        if(ffa())return "FFA 自由混战 · "+matchTitle;
        if(matchMode>=0)return MatchFlow.modeTitle(matchMode)+" · "+matchTitle;
        String rule=mode==Mode.ELIMINATION?"回合淘汰":"复活计分";
        Games.LargeMode large=Games.largeMode(this);
        if(large!=null)return large.title+" · "+rule;
        return duel==Duel.CUSTOM?rule:duel.title+" · "+rule;
    }
    String stateName() { return switch(state) { case WAITING -> matchMode>=0?"正在匹配":"等待准备"; case COUNTDOWN -> "即将开始"; case COPYING -> "准备地图"; case PLAYING -> "对战中"; case RESETTING -> "恢复地图"; }; }
    static String color(int team) { return new String[]{"&c","&9","&a","&e","&d","&b","&6","&f"}[Math.floorMod(team,8)]; }
    static org.bukkit.Color waypointColor(int team) {
        var format=net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.parseChar(color(team).charAt(1));
        return org.bukkit.Color.fromRGB(Objects.requireNonNull(Objects.requireNonNull(format).color()).value());
    }
    static String teamName(int team) { return new String[]{"红队","蓝队","绿队","黄队","紫队","青队","橙队","白队"}[Math.floorMod(team,8)]; }
}

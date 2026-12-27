package cn.qiyuan.arena;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.World;

/** Arena copies have random names and do not run their own level-specific data packs. */
final class SanctuaryFountain {
    static final int PERIOD = 120;
    private final Set<UUID> instances = new HashSet<>();
    private int phase;
    private List<List<Jet>> animation;

    record Jet(double x, double y, double z, Particle.DustOptions color) {}

    static boolean marked(Path world) {
        Path pack = world.resolve("datapacks/arena_sc03");
        return Files.isRegularFile(pack.resolve("pack.mcmeta"), LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(pack.resolve("data/arena_sc03/function/dispatch.mcfunction"), LinkOption.NOFOLLOW_LINKS);
    }

    void attach(World world) {
        // The primary overworld already runs its own scheduled particle function.
        if (world.getEnvironment() != World.Environment.NORMAL || world == Bukkit.getWorlds().getFirst()
                || !marked(world.getWorldFolder().toPath())) return;
        if (animation == null) animation = frames();
        instances.add(world.getUID());
    }

    static List<List<Jet>> frames() {
        var frames = new ArrayList<List<Jet>>(PERIOD);
        for (int i = 0; i < PERIOD; i++) frames.add(new ArrayList<>());
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                SanctuaryFountain.class.getResourceAsStream("/sanctuary-fountain.csv")), StandardCharsets.US_ASCII))) {
            for (String row; (row = reader.readLine()) != null;) {
                String[] p = row.split(",");
                Color color = Color.fromRGB(channel(p[4]), channel(p[5]), channel(p[6]));
                frames.get(Integer.parseInt(p[0])).add(new Jet(Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                        Double.parseDouble(p[3]), new Particle.DustOptions(color, Float.parseFloat(p[7]))));
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot read SC03 animation", ex);
        }
        return frames.stream().map(List::copyOf).toList();
    }

    private static int channel(String part) {
        return (int) Math.round(Double.parseDouble(part) * 255);
    }

    void tick() {
        if (instances.isEmpty()) return;
        var jets = animation.get(phase);
        phase = (phase + 1) % PERIOD;
        for (var it = instances.iterator(); it.hasNext();) {
            World world = Bukkit.getWorld(it.next());
            if (world == null) { it.remove(); continue; }
            if (world.getPlayerCount() == 0) continue;
            // Emit once per instance. The fountain is beyond the normal short particle range.
            var viewers = world.getPlayers();
            for (Jet jet : jets) {
                world.spawnParticle(Particle.DUST, viewers, null, jet.x, jet.y, jet.z,
                        1, 0, 0, 0, 0, jet.color, true);
            }
        }
    }
}

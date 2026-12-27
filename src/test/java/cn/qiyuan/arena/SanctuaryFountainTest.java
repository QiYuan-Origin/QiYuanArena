package cn.qiyuan.arena;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SanctuaryFountainTest {
    @Test void animationKeepsThePlayfieldClear() {
        var frames = SanctuaryFountain.frames();
        assertEquals(120, frames.size());
        assertEquals(1765, frames.stream().mapToInt(java.util.List::size).sum());
        for (var frame : frames) {
            assertTrue(frame.size() >= 12 && frame.size() <= 17);
            for (var jet : frame) {
                assertTrue(jet.x() < -60 && jet.x() > -110 && jet.z() < -30 && jet.z() > -90);
                assertTrue(jet.y() > 64 && jet.y() < 150);
                assertTrue(jet.color().getSize() > 0 && jet.color().getSize() <= 4);
            }
        }
    }
    @Test void ribbonRisesAcrossTheEntirePeriod() {
        var frames = SanctuaryFountain.frames();
        for (int i = 1; i < frames.size(); i++)
            assertEquals(.65, frames.get(i).getFirst().y() - frames.get(i-1).getFirst().y(), .001);
    }
    @Test void onlyOptedInCopiesAreRecognised(@TempDir Path dir) throws Exception {
        Path source = dir.resolve("arena_edit_sc03");
        Path pack = source.resolve("datapacks/arena_sc03");
        assertFalse(SanctuaryFountain.marked(source));
        Files.createDirectories(pack.resolve("data/arena_sc03/function"));
        Files.createFile(pack.resolve("pack.mcmeta"));
        assertFalse(SanctuaryFountain.marked(source));
        Files.createFile(pack.resolve("data/arena_sc03/function/dispatch.mcfunction"));
        Path instance = dir.resolve("arena_match_9404a02b");
        Maps.copy(source, instance);
        assertTrue(SanctuaryFountain.marked(instance));
        assertFalse(SanctuaryFountain.marked(dir.resolve("arena_edit_sc02")));
    }
}

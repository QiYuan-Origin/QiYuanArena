package cn.qiyuan.arena;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PvpWindWallTest {
    static final ArenaBounds SQUARE = new ArenaBounds(true,0,0,64,80,319,true,80,319,false);
    static final ArenaBounds COURT = new ArenaBounds(false,0,0,24,70,140,true,70,140,true);
    static final ArenaBounds CIRCLE = new ArenaBounds(false,0,0,24,70,140,true,70,140,false);
    static Location at(double x,double y,double z) { return new Location(null,x,y,z); }

    @Test void windWallIsClosedForEveryMapUntilExplicitlyEnabled() {
        var rules=PvpRules.defaults();
        assertFalse(rules.windWallEnabled());
        assertFalse(rules.withWindWall(PvpRules.WindWall.DISABLED).windWallEnabled());
        assertTrue(rules.withWindWall(PvpRules.WindWall.ENABLED).windWallEnabled());
    }
    @Test void twoBlockRimIsSymmetricAndExcludesPositionsOutsideTheArena() {
        var arena = new ArenaBounds(true,0,0,48,64,319,true,64,319,false);
        for (double sign : new double[]{-1, 1}) {
            for (double distance : new double[]{46, 46.51, 47.53, 47.7}) {
                assertTrue(PvpWindWall.nearRim(arena, sign * distance, 1.2));
                assertTrue(PvpWindWall.nearRim(arena, 1.2, sign * distance));
            }
            assertFalse(PvpWindWall.nearRim(arena, sign * 45.99, 1.2));
            assertFalse(PvpWindWall.nearRim(arena, sign * 48.1, 1.2));
        }
    }
    @Test void rimUsesActualFacesAndLeavesInteriorChargesAlone() {
        assertTrue(PvpWindWall.nearRim(SQUARE,-64,15));
        assertTrue(PvpWindWall.nearRim(SQUARE,0,62));
        assertFalse(PvpWindWall.nearRim(SQUARE,61.9,0));
        assertFalse(PvpWindWall.nearRim(SQUARE,64,0));
        assertTrue(PvpWindWall.nearRim(COURT,23.75,.25));
        assertFalse(PvpWindWall.nearRim(COURT,21.5,0));
        assertTrue(PvpWindWall.nearRim(CIRCLE,-16,-16));
        assertFalse(PvpWindWall.nearRim(CIRCLE,-15,-15));
        assertFalse(PvpWindWall.nearRim(ArenaBounds.read(null,-64,320),30,15));
    }
    @Test void virtualWallExplodesOnceOnTheInnerFaceAtSweptHeight() {
        Location from=at(63,88,10), to=at(65,86,11);
        Location burst=PvpWindWall.burst(BarrierContact.first(SQUARE,from,to),from,to);
        assertEquals(at(63.75,87,10.5),burst);
        assertEquals(at(63,88,10),from);
        assertNull(BarrierContact.first(SQUARE,from,at(63.9,84,10)));
        from=at(-63,95,-63);to=at(-65,93,-65);
        assertEquals(at(-63.75,94,-63.75),PvpWindWall.burst(BarrierContact.first(SQUARE,from,to),from,to));
    }
    @Test void slideKeepsLegalHeightAndTangentWithoutCrossingOrOpeningAHeightBypass() {
        Location from=at(63.8,93,0), to=at(64.1,94.5,1);
        Location slide=PvpWindWall.slide(SQUARE,from,to,320);
        assertNotNull(slide);
        assertTrue(SQUARE.horizontal(slide.getX(),slide.getZ()));
        assertEquals(94.5,slide.getY());
        assertEquals(1,slide.getZ(),1.e-7);
        assertNull(PvpWindWall.slide(SQUARE,from,at(70,94,0),320));
        assertNull(PvpWindWall.slide(COURT,at(23.5,140,0),at(25,141,0),320));
        assertNull(PvpWindWall.slide(SQUARE,at(63.5,80,0),at(65,79.5,0),320));
        assertTrue(SQUARE.allowsMovement(PvpWindWall.slide(SQUARE,at(63.5,319,0),at(65,320,0),320),320));
        Location corner=PvpWindWall.slide(SQUARE,at(63,90,63),at(64.5,91,64.5),320);
        assertTrue(SQUARE.horizontal(corner.getX(),corner.getZ()));
    }
}

package dev.ldlab.zedex.library.meta;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** The gallery's order as the stored priority list says it. */
public class ArtworkOrderTest {

    private static final List<String> USUAL = Arrays.asList(
            "covers", "backcovers", "physicalmedia", "miximages", "screenshots",
            "titlescreens", "maps", "adverts", "3dboxes", "fanart", "marquees", "custom");

    @Test
    public void nothingStoredIsTheUsualOrder() {
        assertEquals(USUAL, Artwork.galleryOrder(""));
        assertEquals(USUAL, Artwork.galleryOrder(null));
    }

    @Test
    public void aWholeOrderIsTakenAsItStands() {
        List<String> chosen = Arrays.asList(
                "screenshots", "titlescreens", "covers", "maps", "backcovers",
                "custom", "physicalmedia", "miximages", "adverts", "3dboxes", "marquees", "fanart");
        assertEquals(chosen, Artwork.galleryOrder(String.join(",", chosen)));
    }

    /** A short list leads; whatever it leaves out follows in the usual order. */
    @Test
    public void whatALeavesOutFollowsInTheUsualOrder() {
        assertEquals(Arrays.asList(
                "screenshots", "titlescreens", "covers", "backcovers", "physicalmedia",
                "miximages", "maps", "adverts", "3dboxes", "fanart", "marquees", "custom"),
                Artwork.galleryOrder("screenshots,titlescreens"));
    }

    /** Unknown names - from a later version - and repeats are dropped, nothing lost. */
    @Test
    public void unknownAndRepeatedNamesAreDropped() {
        assertEquals(Arrays.asList(
                "maps", "covers", "backcovers", "physicalmedia", "miximages",
                "screenshots", "titlescreens", "adverts", "3dboxes", "fanart", "marquees",
                "custom"),
                Artwork.galleryOrder("wheels, maps ,maps"));
    }
}

package li.masciul.sugardaddi.data.sources.openfoodfacts.mappers;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

/**
 * Brands of OFF products, from the product API text and from search-a-licious
 * taxonomy ids (real values from 2026-12-02 responses).
 */
public class OffBrandsTest {

    // ========== product API text ==========

    @Test
    public void fromText_splitsCleansAndKeepsOrder() {
        // Ricoré 3033710073467 on the product API
        assertEquals(Arrays.asList("Nestlé", "NESTLE FRANCE", "Ricoré"),
                OffBrands.fromText("Nestlé, NESTLE FRANCE, Ricoré®"));
    }

    @Test
    public void fromText_dropsUnknownEmptyAndDuplicates() {
        assertEquals(Collections.singletonList("Leffe"),
                OffBrands.fromText(" Leffe , unknown, , LEFFE™"));
        assertEquals(Collections.emptyList(), OffBrands.fromText(""));
        assertEquals(Collections.emptyList(), OffBrands.fromText(null));
    }

    // ========== search-a-licious ids ==========

    @Test
    public void fromTags_slugIsMadeReadable() {
        assertEquals(Collections.singletonList("Nestle"),
                OffBrands.fromTags(Collections.singletonList("xx:nestle")));
        assertEquals("Mon Bio Jardin", OffBrands.fromTag("xx:mon-bio-jardin"));
    }

    @Test
    public void fromTags_rawTextIsKeptAsWritten() {
        // Nutella 3017620425035 on search-a-licious
        assertEquals(Arrays.asList("Nutella", "FERRERO FRANCE COMMERCIALE"),
                OffBrands.fromTags(Arrays.asList("xx:nutella", "xx:FERRERO FRANCE COMMERCIALE")));
    }

    @Test
    public void fromTags_dropsEmptyAndDuplicateIds() {
        assertEquals(Collections.singletonList("Ferrero"),
                OffBrands.fromTags(Arrays.asList("xx:ferrero", "xx:", null, "xx:ferrero")));
        assertEquals(Collections.emptyList(), OffBrands.fromTags(null));
    }

    // ========== key ==========

    @Test
    public void key_ignoresAccentsCaseSignsAndPunctuation() {
        assertEquals("nestle", OffBrands.key("Nestlé®"));
        assertEquals("nestle", OffBrands.key("NESTLE"));
        assertEquals("nestle", OffBrands.key("xx:nestle"));
        assertEquals("nestle", OffBrands.key("Nestle™ "));
        assertEquals("ben-jerry-s", OffBrands.key("Ben & Jerry's"));
        assertEquals("coca-cola", OffBrands.key("Coca Cola"));
        assertEquals("haagen-dazs", OffBrands.key("Häagen-Dazs"));
    }

    @Test
    public void key_keepsOtherScripts() {
        // A brand written in Korean gets a real key (not an empty one), the
        // same with or without a trademark sign
        String key = OffBrands.key("비비고");
        assertFalse(key.isEmpty());
        assertEquals(key, OffBrands.key("비비고®"));
    }

    // ========== clean / join ==========

    @Test
    public void clean_andJoin() {
        assertEquals("Coca-Cola", OffBrands.clean("  Coca-Cola®  "));
        assertNull(OffBrands.clean("Unknown"));
        assertNull(OffBrands.clean("®"));
        assertEquals("Nestlé, Ricoré", OffBrands.join(Arrays.asList("Nestlé", "Ricoré")));
        assertNull(OffBrands.join(Collections.emptyList()));
    }
}

package li.masciul.sugardaddi.data.sources.openfoodfacts.mappers;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Names and alcohol on the four real OFF records checked on 2026-11-22
 * (API v2, fields copied as returned; "" kept where OFF returns "").
 */
public class OffProductNamesTest {

    private static final double EPS = 1e-9;

    // ========== names: the four records ==========

    /** 5410228222958 Leffe 75 cl: main language nl, names "" except fr "Blonde". */
    @Test
    public void leffe75cl_frenchNameUsedInEnglish() {
        String name = OffProductNames.pick("en", null, "Blonde", "", null, "Bière", "", "Leffe");
        assertEquals("Blonde", name);
        assertEquals("Leffe Blonde", OffProductNames.withBrand(name, "Leffe"));
    }

    /** 5410769100098 La Chouffe: fr "La Chouffe", the brand is already in it. */
    @Test
    public void laChouffe_brandAlreadyInName() {
        String name = OffProductNames.pick("en", null, "La Chouffe", "", null, "Bière forte", "", "Chouffe");
        assertEquals("La Chouffe", name);
        assertEquals("La Chouffe", OffProductNames.withBrand(name, "Chouffe"));
    }

    /** 5410228197089 Leffe Rituel: main name filled. */
    @Test
    public void rituel_mainName() {
        String name = OffProductNames.pick("en", null, "Rituel 9°", "Rituel 9°", null, "", "", "Leffe");
        assertEquals("Rituel 9°", name);
        assertEquals("Leffe Rituel 9°", OffProductNames.withBrand(name, "Leffe"));
    }

    /** 5410769300085 Chouffe IPA: English name, empty brands. */
    @Test
    public void chouffeIpa_englishName_noBrand() {
        String name = OffProductNames.pick("en", "Chouffe IPA", "Chouffe", "Chouffe", null, "", "", "");
        assertEquals("Chouffe IPA", name);
        assertEquals("Chouffe IPA", OffProductNames.withBrand(name, ""));
    }

    /**
     * 3033710073467 Ricore: the name contains the third brand, no prefix; the
     * trademark sign goes (clean()).
     */
    @Test
    public void ricore_nameContainsAnotherListedBrand() {
        String name = "Chicorée & Café, RICORÉ® L'Original, Boîte de 100g";
        String brands = "Nestlé, NESTLE FRANCE, Ricoré";
        assertEquals("Chicorée & Café, RICORÉ L'Original, Boîte de 100g",
                OffProductNames.withBrand(name, brands));
        assertEquals("Nestlé Nesquik", OffProductNames.withBrand("Nesquik", "Nestlé, NESTLE FRANCE"));
    }

    // ========== names: order and edges ==========

    @Test
    public void french_requestedFirst_thenMain_thenEnglish() {
        assertEquals("Lait", OffProductNames.pick("fr", "Milk", "Lait", "Melk", null, null, null, null));
        assertEquals("Melk", OffProductNames.pick("fr", "Milk", "", "Melk", null, null, null, null));
        assertEquals("Milk", OffProductNames.pick("fr", "Milk", null, "  ", null, null, null, null));
    }

    @Test
    public void genericNames_thenBrand_thenNothing() {
        assertEquals("Bière", OffProductNames.pick("en", "", "", "", null, "Bière", "", "Leffe"));
        assertEquals("Leffe", OffProductNames.pick("en", "", "", "", "", "", "", "Leffe, AB InBev"));
        assertNull(OffProductNames.pick("en", null, null, null, null, null, null, "unknown"));
    }

    @Test
    public void withBrand_ignoresCaseAndAccents_andHandlesNoName() {
        assertEquals("Château Margaux", OffProductNames.withBrand("Château Margaux", "chateau"));
        assertEquals("Leffe", OffProductNames.withBrand(null, "Leffe, AB InBev"));
        assertNull(OffProductNames.withBrand(" ", null));
        assertTrue(OffProductNames.titleIsBrand("Leffe", "Leffe, AB InBev"));
        assertFalse(OffProductNames.titleIsBrand("Leffe Blonde", "Leffe"));
    }

    // ========== alcohol ==========

    /** Chouffe IPA: alcohol 9 "% vol", per 100 ml. */
    // ========== cleaning ==========

    @Test
    public void clean_removesTrademarkSigns() {
        // Ricoré 3033710073467: "RICORÉ®" in the name
        assertEquals("Chicorée & Café, RICORÉ L'Original, Recharge de 180g",
                OffProductNames.clean("Chicorée & Café, RICORÉ® L'Original, Recharge de 180g",
                        "Nestlé, Ricoré"));
        assertEquals("Coca-Cola Zero", OffProductNames.clean("Coca-Cola™ Zero", null));
    }

    @Test
    public void clean_keepsARepeatedBrandOnce_atItsFirstPlace() {
        assertEquals("Ricoré L'Original",
                OffProductNames.clean("Ricoré L'Original, Ricoré", "Nestlé, Ricoré"));
        assertEquals("Nutella Biscuits",
                OffProductNames.clean("Nutella Biscuits - NUTELLA®", "Nutella, Ferrero"));
        // Accents and case ignored, the first spelling is the one kept
        assertEquals("RICORÉ au lait",
                OffProductNames.clean("RICORÉ au lait ricore", "Ricoré"));
    }

    @Test
    public void clean_wholeWordsOnly() {
        // "Lu" is not in "Lulu": nothing removed
        assertEquals("Lu Lulu", OffProductNames.clean("Lu Lulu", "Lu"));
        assertEquals("Petit Lu", OffProductNames.clean("Petit Lu Lu", "LU"));
    }

    @Test
    public void clean_nullAndOnlySigns() {
        assertNull(OffProductNames.clean(null, "Nestlé"));
        assertEquals("", OffProductNames.clean("®", null));
    }

    @Test
    public void pick_usesTheCleanedNames() {
        // A name made only of a sign is no name: the next one is used
        assertEquals("Ricoré au lait",
                OffProductNames.pick("fr", null, "®", "Ricoré au lait®", null, null, null, "Ricoré"));
    }

    @Test
    public void withBrand_cleansAndMatchesWholeWords() {
        assertEquals("Chicorée & Café, RICORÉ L'Original",
                OffProductNames.withBrand("Chicorée & Café, RICORÉ® L'Original", "Nestlé, Ricoré"));
        // "Lulu" does not contain the brand "Lu": the brand goes in front
        assertEquals("Lu Lulu", OffProductNames.withBrand("Lulu", "Lu"));
    }

    @Test
    public void alcohol_percentVolToGrams() {
        assertEquals(7.101, OffAlcohol.gramsPer100ml(9.0, true), EPS);
    }

    @Test
    public void alcohol_per100g_orImpossible_isEmpty() {
        assertNull(OffAlcohol.gramsPer100ml(9.0, false));
        assertNull(OffAlcohol.gramsPer100ml(120.0, true));
        assertNull(OffAlcohol.gramsPer100ml(null, true));
        assertEquals(0.0, OffAlcohol.gramsPer100ml(0.0, true), EPS);
    }
}

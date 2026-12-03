package li.masciul.sugardaddi.data.sources.openfoodfacts.mappers;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * OffBrands - the brands of an Open Food Facts product, cleaned the same way
 * whichever API they come from.
 *
 * TWO SHAPES, ONE RESULT:
 * - OFF product API (v2): "brands" is the text as typed by contributors,
 *   comma-separated: "Nestlé, NESTLE FRANCE, Ricoré®".
 * - Search-a-licious 2.0: "brands" is the list of brand taxonomy ids
 *   (brands_tags): ["xx:nestle"], sometimes a raw text behind the prefix
 *   ["xx:nutella", "xx:FERRERO FRANCE COMMERCIALE"]. "xx:" is OFF's
 *   "no language" prefix: brands are not translated.
 * Both become the same list of display names, stored as one comma-separated
 * text (FoodProduct.brand), so OffProductNames (title, brand line) works the
 * same on both.
 *
 * CLEANING (display only, never a guess):
 * - trademark signs removed (®, ™, ©), spaces collapsed, ends trimmed;
 * - "unknown" and empty entries dropped;
 * - duplicates dropped by comparison key ("Nestlé" and "NESTLE" are one
 *   brand, the first spelling is kept).
 * A taxonomy id that is a slug ("mon-bio-jardin") is made readable ("Mon Bio
 * Jardin"); accents and apostrophes cannot be rebuilt from a slug. The OFF
 * brands taxonomy (official spellings, "Nestlé", "Coca-Cola") will replace
 * that fallback: see the reference data strategy in the project docs.
 *
 * Pure Java (no Android types), covered by OffBrandsTest.
 */
public final class OffBrands {

    /** OFF's prefix for language-less taxonomy entries, used by every brand. */
    public static final String LANGUAGE_LESS_PREFIX = "xx:";

    /** A taxonomy id prefix: two or three lower-case letters and a colon. */
    private static final Pattern LANGUAGE_PREFIX = Pattern.compile("^[a-z]{2,3}:");

    /** A slug: lower-case letters (any script), digits and hyphens only. */
    private static final Pattern SLUG = Pattern.compile("^[\\p{Ll}\\p{Nd}]+(-[\\p{Ll}\\p{Nd}]+)*$");

    private static final Pattern TRADEMARK_SIGNS = Pattern.compile("[®™©]");

    private OffBrands() { /* no instances */ }

    // ========================================================================
    // FROM EACH API
    // ========================================================================

    /**
     * Brands from the product API's text: "Nestlé, NESTLE FRANCE, Ricoré®"
     * gives [Nestlé, NESTLE FRANCE, Ricoré].
     */
    public static List<String> fromText(String brands) {
        if (brands == null) return Collections.emptyList();
        List<String> names = new ArrayList<>();
        for (String part : brands.split(",")) {
            names.add(clean(part));
        }
        return distinct(names);
    }

    /**
     * Brands from search-a-licious taxonomy ids: ["xx:nestle"] gives [Nestle],
     * ["xx:FERRERO FRANCE COMMERCIALE"] keeps the text as written.
     */
    public static List<String> fromTags(List<String> tags) {
        if (tags == null) return Collections.emptyList();
        List<String> names = new ArrayList<>();
        for (String tag : tags) {
            names.add(fromTag(tag));
        }
        return distinct(names);
    }

    /**
     * One taxonomy id as a display name: prefix removed, a slug made readable,
     * any other text cleaned and kept as written. Null when nothing is left.
     */
    public static String fromTag(String tag) {
        if (tag == null) return null;
        String value = LANGUAGE_PREFIX.matcher(tag.trim()).replaceFirst("");
        if (SLUG.matcher(value).matches()) {
            return clean(readableSlug(value));
        }
        return clean(value);
    }

    // ========================================================================
    // SHARED HELPERS
    // ========================================================================

    /**
     * One brand cleaned for display: trademark signs removed, spaces collapsed,
     * ends trimmed. Null for an empty text or "unknown".
     */
    public static String clean(String brand) {
        if (brand == null) return null;
        String cleaned = TRADEMARK_SIGNS.matcher(brand).replaceAll("")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.isEmpty() || cleaned.equalsIgnoreCase("unknown")) return null;
        return cleaned;
    }

    /**
     * Comparison key: accents, trademark signs and case ignored, every run of
     * characters that are not letters or digits (in any script) becomes one
     * hyphen. "Nestlé®", "NESTLE" and "xx:nestle" all give "nestle";
     * "Ben & Jerry's" gives "ben-jerry-s". Letters of other scripts are kept,
     * so a name written in Korean or Japanese does not give an empty key.
     */
    public static String key(String brand) {
        if (brand == null) return "";
        String value = LANGUAGE_PREFIX.matcher(brand.trim()).replaceFirst("");
        value = TRADEMARK_SIGNS.matcher(value).replaceAll("");
        value = Normalizer.normalize(value, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        value = value.toLowerCase(Locale.ROOT);
        value = value.replaceAll("[^\\p{L}\\p{Nd}]+", "-");
        return value.replaceAll("^-+|-+$", "");
    }

    /** The brands as one text, comma-separated, or null when there are none. */
    public static String join(List<String> brands) {
        if (brands == null || brands.isEmpty()) return null;
        return String.join(", ", brands);
    }

    // ========================================================================
    // INTERNALS
    // ========================================================================

    /** Nulls dropped, one entry per key, first spelling kept, order kept. */
    private static List<String> distinct(List<String> names) {
        Map<String, String> byKey = new LinkedHashMap<>();
        for (String name : names) {
            if (name == null) continue;
            String key = key(name);
            if (!key.isEmpty() && !byKey.containsKey(key)) byKey.put(key, name);
        }
        return new ArrayList<>(byKey.values());
    }

    /** "mon-bio-jardin" gives "Mon Bio Jardin": words split, each capitalized. */
    private static String readableSlug(String slug) {
        StringBuilder result = new StringBuilder();
        for (String word : slug.split("-")) {
            if (word.isEmpty()) continue;
            if (result.length() > 0) result.append(' ');
            result.appendCodePoint(Character.toUpperCase(word.codePointAt(0)));
            result.append(word.substring(Character.charCount(word.codePointAt(0))));
        }
        return result.toString();
    }
}

package li.masciul.sugardaddi.data.sources.openfoodfacts.mappers;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OffProductNames - which name an Open Food Facts product gets, and how it is shown.
 *
 * WHY: OFF records often have an empty name in their main language. Belgian beers
 * entered in Dutch are typical: product_name and product_name_nl are "" while the
 * only name is product_name_fr ("Blonde", "La Chouffe"). Reading the requested
 * language and the main language only gave "Unknown Product" on such records.
 *
 * Only the app's languages (EN, FR) and the record's main name are read. Other
 * language fields are not trusted blindly: on 5410769100098 product_name_de holds
 * Hebrew text with the volume in it.
 *
 * CLEANING (clean(), used by pick() and withBrand(), so by both OFF APIs and
 * for products already stored): trademark signs removed ("RICORÉ®" reads
 * "RICORÉ"), and a brand of the product written several times in the name is
 * kept once, at its first place ("Ricoré L'Original, Ricoré" reads "Ricoré
 * L'Original"). Whole words only, accents and case ignored. Writing the brand
 * with its official spelling ("RICORÉ" -> "Ricoré") needs the reference brand
 * table (claude/reference-data-strategy.md).
 *
 * Pure Java on purpose (no Android types) so it can be unit tested.
 */
public final class OffProductNames {

    private OffProductNames() { /* no instances */ }

    /**
     * Name to store for a product, or null when the record has none at all
     * (the screen then shows R.string.unknown_product).
     *
     * Order:
     *   1. name in the requested language
     *   2. product_name (the record's main language)
     *   3. name in the other app language
     *   4. generic name, same order (requested, main, other)
     *   5. first brand
     *
     * @param language requested language ("en" or "fr")
     */
    public static String pick(String language,
                              String nameEn, String nameFr, String name,
                              String genericEn, String genericFr, String generic,
                              String brands) {
        boolean fr = "fr".equals(language);
        String requestedName = fr ? nameFr : nameEn;
        String otherName = fr ? nameEn : nameFr;
        String requestedGeneric = fr ? genericFr : genericEn;
        String otherGeneric = fr ? genericEn : genericFr;

        return firstNonBlank(clean(requestedName, brands), clean(name, brands),
                clean(otherName, brands), clean(requestedGeneric, brands),
                clean(generic, brands), clean(otherGeneric, brands),
                firstBrand(brands));
    }

    /**
     * A name ready to show: trademark signs (®, ™, ©) removed, each of the
     * product's brands kept once (later repeats removed with the separator in
     * front of them), spaces and separators tidied. Null stays null.
     *
     * @param brands OFF's comma-separated "brands" field (cleaned by OffBrands)
     */
    public static String clean(String name, String brands) {
        if (name == null) return null;
        String result = TRADEMARK_SIGNS.matcher(name).replaceAll("");
        if (brands != null) {
            for (String brand : brands.split(",")) {
                Pattern pattern = brandPattern(brand);
                if (pattern != null) result = keepFirst(result, pattern);
            }
        }
        return tidy(result);
    }

    /**
     * First brand of OFF's comma-separated "brands" field ("Leffe, AB InBev" gives
     * "Leffe"), or null when there is none. "unknown" counts as none, as in the
     * detail and search screens.
     */
    public static String firstBrand(String brands) {
        if (brands == null) return null;
        String first = brands.split(",")[0].trim();
        if (first.isEmpty() || first.equalsIgnoreCase("unknown")) return null;
        return first;
    }

    /**
     * Title shown for a product: the first brand in front of the name, unless the
     * name already contains one of the listed brands ("Blonde" + "Leffe" gives
     * "Leffe Blonde"; "La Chouffe" + "Chouffe" stays "La Chouffe"; "Chicorée &
     * Café, RICORÉ® L'Original" + "Nestlé, NESTLE FRANCE, Ricoré" stays as it is,
     * the name already names its brand). Accents and case are ignored in that
     * check. Display only: the stored name is not changed.
     *
     * @param brands OFF's comma-separated "brands" field, as is
     * @return the title, or null when there is neither a name nor a brand
     */
    public static String withBrand(String name, String brands) {
        String brand = firstBrand(brands);
        String cleaned = clean(name, brands);
        boolean hasName = cleaned != null && !cleaned.isEmpty();
        if (!hasName) return brand;
        String trimmed = cleaned;
        if (brand == null || containsAnyBrand(trimmed, brands)) {
            return trimmed;
        }
        return brand + " " + trimmed;
    }

    /**
     * Does the name contain any of the comma-separated brands, as whole words?
     * ("Petit Lu" contains "Lu", "Lulu" does not.)
     */
    private static boolean containsAnyBrand(String name, String brands) {
        String folded = fold(name);
        for (String brand : brands.split(",")) {
            Pattern pattern = brandPattern(brand);
            if (pattern != null && pattern.matcher(folded).find()) return true;
        }
        return false;
    }

    /**
     * True when the brand line under the title would only repeat it (the title is
     * the brand itself, as when the record has no name at all).
     */
    public static boolean titleIsBrand(String title, String brands) {
        String brand = firstBrand(brands);
        return brand != null && title != null
                && normalize(title.trim()).equals(normalize(brand));
    }

    // ========== HELPERS ==========

    private static final Pattern TRADEMARK_SIGNS = Pattern.compile("[\u00ae\u2122\u00a9]");

    /** Separators that go with a repeated brand: spaces, commas, dashes, slashes. */
    private static final String SEPARATORS = "[\\s,;/|\\-\u2013\u2014\u00b7]*";

    /**
     * Whole-word pattern of a brand on folded text (see fold()): its words in
     * order, any punctuation or spaces between them ("Ben & Jerry's" matches
     * "BEN & JERRY'S"). Null for an empty or "unknown" brand.
     */
    private static Pattern brandPattern(String brand) {
        if (brand == null) return null;
        String trimmed = brand.trim();
        if (trimmed.isEmpty() || trimmed.equalsIgnoreCase("unknown")) return null;
        StringBuilder regex = new StringBuilder();
        for (String word : fold(trimmed).split("[^\\p{L}\\p{N}]+")) {
            if (word.isEmpty()) continue;
            if (regex.length() > 0) regex.append("[^\\p{L}\\p{N}]+");
            regex.append(Pattern.quote(word));
        }
        if (regex.length() == 0) return null;
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + regex + "(?![\\p{L}\\p{N}])");
    }

    /**
     * The first match of the brand stays, later ones go, each with the
     * separators in front of it. Matching runs on fold(text), which has the
     * same length, so positions apply to the original text.
     */
    private static String keepFirst(String text, Pattern brand) {
        Matcher matcher = brand.matcher(fold(text));
        if (!matcher.find()) return text;
        StringBuilder result = new StringBuilder();
        int copied = 0;
        while (matcher.find()) {
            int start = matcher.start();
            // Take the separators just before the repeat with it
            while (start > copied && String.valueOf(text.charAt(start - 1)).matches(SEPARATORS)) {
                start--;
            }
            result.append(text, copied, start);
            copied = matcher.end();
        }
        result.append(text.substring(copied));
        return result.toString();
    }

    /** Spaces collapsed, no space before a comma, no separator at either end. */
    private static String tidy(String text) {
        String result = text.replaceAll("\\s+", " ")
                .replaceAll(" ,", ",")
                .replaceAll(",{2,}", ",")
                .trim();
        return result.replaceAll("^[,;/|\\-\\s]+|[,;/|\\-\\s]+$", "");
    }

    /**
     * Lower case and accents removed, character by character, so the result
     * has exactly the length of the text ("RICORÉ" gives "ricore") and match
     * positions found on it apply to the original.
     */
    private static String fold(String text) {
        StringBuilder folded = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            String decomposed = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
            char base = decomposed.isEmpty() ? c : decomposed.charAt(0);
            folded.append(Character.toLowerCase(base));
        }
        return folded.toString();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return null;
    }

    /** Lower case, accents removed: "Château" and "chateau" compare equal. */
    private static String normalize(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}

package li.masciul.sugardaddi.data.sources.openfoodfacts.mappers;

import android.util.Log;

import li.masciul.sugardaddi.core.enums.DataSourceType;
import li.masciul.sugardaddi.data.sources.openfoodfacts.OpenFoodFactsConstants;
import li.masciul.sugardaddi.data.sources.openfoodfacts.api.dto.SearchAliciousHit;
import li.masciul.sugardaddi.data.sources.openfoodfacts.api.dto.SearchAliciousResponse;
import li.masciul.sugardaddi.core.models.FoodProduct;

import java.util.ArrayList;
import java.util.List;

/**
 * SearchAliciousMapper - Maps search-a-licious DTOs to domain models
 *
 * PURPOSE:
 * Converts SearchAliciousHit (Elasticsearch documents) to FoodProduct domain models
 * for use in search results and list views.
 *
 * KEY DIFFERENCES FROM OpenFoodFactsMapper:
 * - SearchAlicious returns PARTIAL data (optimized for search performance)
 * - Field names differ (nutrition_grades vs nutrition_grade)
 * - No nutrition data - use OFF v2 API for product details
 * - Has ES-specific fields (completeness, _score)
 *
 * SAME NAMES AND BRANDS AS THE PRODUCT API (Romain, 2026-12-01): the name goes
 * through OffProductNames.pick() with the same fields (names, generic names,
 * first brand), the brands through OffBrands (taxonomy ids here, text there),
 * so a card and the detail screen show the same title and brand.
 *
 * CATEGORY (search-a-licious 2.0): the agribalyse names (EN and FR) are no
 * longer indexed. Until the reference data gives Ciqual names (OFF category ->
 * Ciqual code -> Ciqual 2025 name), the card's category is the most specific
 * English category id, shown in English only; in French there is none (an
 * English line under a French card would read as a mistake). The detail call
 * and the stored product bring the full category.
 */
public class SearchAliciousMapper {

    private static final String TAG = "SearchAliciousMapper";

    // ========== PUBLIC API ==========

    /**
     * Map search response to list of domain products.
     * Filters out invalid products (no barcode, no name, insufficient completeness).
     *
     * @param response SearchAlicious response with hits
     * @param language Requested display language ("en", "fr")
     * @return List of mapped FoodProducts, empty if no valid products
     */
    public static List<FoodProduct> mapSearchResponse(SearchAliciousResponse response, String language) {
        List<FoodProduct> products = new ArrayList<>();

        if (response == null || !response.hasResults()) {
            Log.d(TAG, "Search response is empty or null");
            return products;
        }

        int validCount = 0;
        int skippedCount = 0;

        for (SearchAliciousHit hit : response.getHits()) {
            FoodProduct product = mapToDomainModel(hit, language);
            if (product != null) {
                products.add(product);
                validCount++;
            } else {
                skippedCount++;
            }
        }

        Log.d(TAG, String.format("Mapped %d products, skipped %d invalid hits",
                validCount, skippedCount));

        return products;
    }

    /**
     * Map single SearchAliciousHit to a lightweight FoodProduct for list display.
     *
     * Contains: name, brand, category (bilingual), images, scores, quantity.
     * Does NOT contain: full nutrition, allergen details, full ingredients.
     * Use the OFF v2 API (OpenFoodFactsMapper) to enrich with complete data.
     *
     * @param hit      SearchAlicious hit (Elasticsearch document)
     * @param language Requested display language ("en", "fr")
     * @return FoodProduct or null if invalid (no code, no name)
     */
    public static FoodProduct mapToDomainModel(SearchAliciousHit hit, String language) {
        if (hit == null || hit.getCode() == null || hit.getCode().trim().isEmpty()) {
            Log.w(TAG, "Invalid hit: null or missing barcode");
            return null;
        }

        // Same name chain as the product API; nothing at all (no name, no
        // generic name, no brand): not shown.
        if (nameOf(hit, language) == null) {
            Log.w(TAG, "Skipping product " + hit.getCode() + ": no name and no brand");
            return null;
        }

        // Create product with unified source identifier
        FoodProduct product = new FoodProduct(OpenFoodFactsConstants.SOURCE_ID, hit.getCode());
        product.setDataSource(DataSourceType.fromString(OpenFoodFactsConstants.SOURCE_ID));
        product.setBarcode(hit.getCode());

        mapProductInfo(product, hit, language);
        mapImages(product, hit);
        mapQualityScores(product, hit);
        mapCategory(product, hit, language);
        mapMetadata(product, hit);

        product.setLastUpdated(System.currentTimeMillis());

        return product;
    }

    // ========== PRIVATE MAPPING METHODS ==========

    /**
     * Map product basic info with language handling.
     *
     * Sets current language, name, brand, and quantity on the product.
     * The name is stored in the primary language field; the other language
     * is stored in translations if available (handled in mapCategory for categories,
     * and here for names via the hit's localization helpers).
     */
    private static void mapProductInfo(FoodProduct product, SearchAliciousHit hit, String language) {
        product.setCurrentLanguage(language);

        // Product name in the requested language (OffProductNames order)
        String name = nameOf(hit, language);
        if (name != null) {
            product.setName(name, language);
        }

        // The other app language's name, when the hit has one of its own
        // (not the shared fallbacks): setName(name, lang) routes it into the
        // translations map.
        String otherLang = "en".equals(language) ? "fr" : "en";
        String otherName = "en".equals(otherLang) ? hit.getProductNameEn() : hit.getProductNameFr();
        if (otherName != null && !otherName.trim().isEmpty()) {
            product.setName(otherName.trim(), otherLang);
        }

        // Brands: taxonomy ids made display names, stored like the product
        // API's text ("Nestle, Ferrero") so titles and brand lines read the same.
        String brands = brandsOf(hit);
        if (brands != null) {
            product.setBrand(brands, language);
        }

        // Quantity (language-independent)
        if (hit.getQuantity() != null && !hit.getQuantity().trim().isEmpty()) {
            product.setQuantity(hit.getQuantity());
        }
    }

    /** The hit's brands as one display text ("Nestle, Ferrero"), or null. */
    private static String brandsOf(SearchAliciousHit hit) {
        return OffBrands.join(OffBrands.fromTags(hit.getBrands()));
    }

    /** Name to show, in the same order as the product API (OffProductNames.pick()). */
    private static String nameOf(SearchAliciousHit hit, String language) {
        return OffProductNames.pick(language,
                hit.getProductNameEn(), hit.getProductNameFr(), hit.getProductName(),
                hit.getGenericNameEn(), hit.getGenericNameFr(), hit.getGenericName(),
                brandsOf(hit));
    }

    /**
     * Map images: hero from the display-tier URL, thumbnail from the small-tier URL.
     *
     * Mirrors OpenFoodFactsMapper so imageUrl always carries the display-quality
     * (hero) image and thumbnailUrl the small (list) image. The search card binds
     * the thumbnail (resolveProductThumbnailSource), so list performance is
     * unaffected; only the hero and full-screen viewer benefit from the larger URL.
     */
    private static void mapImages(FoodProduct product, SearchAliciousHit hit) {
        // Hero: prefer the front display image, fall back to the generic one.
        String heroUrl = hit.getImageFrontUrl();
        if (heroUrl == null || heroUrl.trim().isEmpty()) {
            heroUrl = hit.getImageUrl();
        }
        if (heroUrl != null && !heroUrl.trim().isEmpty()) {
            // Upgrade the 400px display URL to the full-resolution original for the hero.
            product.setImageUrl(OffImageUrls.toFullResolutionUrl(heroUrl));
        }

        // Thumbnail: prefer the small front image, fall back to the small generic.
        String thumbUrl = hit.getImageFrontSmallUrl();
        if (thumbUrl == null || thumbUrl.trim().isEmpty()) {
            thumbUrl = hit.getImageSmallUrl();
        }
        if (thumbUrl != null && !thumbUrl.trim().isEmpty()) {
            product.setThumbnailUrl(thumbUrl);
        }
    }

    /**
     * Map quality scores (Nutri-Score, EcoScore, NOVA).
     *
     * Searchalicious field names differ from OFF v2:
     * - "nutrition_grades" (plural) here vs "nutrition_grade" (singular) in OFF v2
     * - "environmental_score_grade" here vs "ecoscore_grade" in OFF v2
     * - Both use lowercase letters (a-e / a-f); "unknown" is skipped
     */
    private static void mapQualityScores(FoodProduct product, SearchAliciousHit hit) {
        // Nutri-Score: normalize to uppercase (A-E)
        if (hit.getNutritionGrades() != null && !hit.getNutritionGrades().trim().isEmpty()) {
            String nutriScore = hit.getNutritionGrades().trim();
            if (nutriScore.length() == 1) {
                product.setNutriScore(nutriScore.toUpperCase());
            }
        }

        // Green-Score (EcoScore): normalize to uppercase (A-F)
        String grade = hit.getEnvironmentalScoreGrade();
        if (grade != null && !grade.trim().isEmpty()) {
            String ecoScore = grade.trim();
            if (ecoScore.length() == 1) {
                product.setEcoScore(ecoScore.toUpperCase());
            }
        }

        // NOVA group (1-4, language-independent)
        if (hit.getNovaGroup() != null) {
            product.setNovaGroup(String.valueOf(hit.getNovaGroup()));
        }
    }

    /**
     * Category and hierarchy from the category taxonomy ids.
     *
     * Display: the most specific genuinely English id, cleaned ("en:instant-
     * chicory" gives "Instant chicory"), stored for English only. French cards
     * get none until the reference data maps categories to Ciqual names (the
     * agribalyse names EN / FR were dropped by search-a-licious 2.0).
     * Hierarchy: the ids as given, broadest first.
     */
    private static void mapCategory(FoodProduct product, SearchAliciousHit hit, String language) {
        if ("en".equals(language)) {
            String bestTag = getMostSpecificEnglishTag(hit.getCategories());
            if (bestTag != null) {
                String cleaned = cleanCategoryTag(bestTag);
                if (!cleaned.isEmpty()) {
                    product.setCategoriesText(cleaned, language);
                }
            }
        }

        if (hit.getCategories() != null && !hit.getCategories().isEmpty()) {
            product.setCategoryHierarchy(hit.getCategories());
        }
    }

    /**
     * Map metadata: completeness score.
     *
     * No serving size here: the only size a search hit carries is "quantity", the
     * PACKAGE's net quantity ("400 g", "1 L"). It used to be mapped as the serving
     * size, so an item opened from search defaulted to the whole package. The real
     * serving size arrives with the full product (OpenFoodFactsMapper).
     */
    private static void mapMetadata(FoodProduct product, SearchAliciousHit hit) {
        // Completeness maps to data quality fields
        if (hit.getCompleteness() != null) {
            product.setDataCompleteness(hit.getCompleteness().floatValue());
            product.setDataQualityScore((int) (hit.getCompleteness() * 100));
        }
    }

    // ========== UTILITY METHODS ==========

    /**
     * Clean an OFF category tag for display.
     * Removes the language prefix and formats as sentence case (first word capitalized).
     *
     * Examples:
     * - "en:biscuits-and-cakes"         → "Biscuits and cakes"
     * - "en:dark-chocolate-biscuits"    → "Dark chocolate biscuits"
     * - "fr:produits-laitiers"          → "Produits laitiers"
     * - "en:plain-skyrs"                → "Plain skyrs"
     *
     * Note: Sentence case (only first word) is intentional - these are category names,
     * not titles. Title case (every word capitalized) looks odd for long category names.
     *
     * @param categoryTag Raw category tag from OFF/Searchalicious
     * @return Cleaned, displayable category name
     */
    private static String cleanCategoryTag(String categoryTag) {
        if (categoryTag == null || categoryTag.trim().isEmpty()) {
            return "";
        }

        String cleaned = categoryTag.trim();

        // Remove language prefix (e.g., "en:", "fr:")
        int colonIndex = cleaned.indexOf(':');
        if (colonIndex >= 0 && colonIndex < cleaned.length() - 1) {
            cleaned = cleaned.substring(colonIndex + 1);
        }

        // Replace hyphens and underscores with spaces
        cleaned = cleaned.replace("-", " ").replace("_", " ");

        // Sentence case: capitalize only the first character
        if (!cleaned.isEmpty()) {
            cleaned = Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1).toLowerCase();
        }

        return cleaned;
    }

    /**
     * Get the most specific English category tag from a categories_tags list.
     *
     * Walks the list from end to start (most→least specific) and returns the
     * last tag that has a genuinely English slug. Skips tags where the slug
     * content is detectably French or another language, even if prefixed "en:".
     *
     * @param tags List of category tags from Searchalicious
     * @return Most specific real-English tag, or null if none found
     */
    private static String getMostSpecificEnglishTag(List<String> tags) {
        if (tags == null || tags.isEmpty()) return null;

        for (int i = tags.size() - 1; i >= 0; i--) {
            String tag = tags.get(i);
            if (tag != null && tag.startsWith("en:") && isLikelyEnglishTag(tag)) {
                return tag;
            }
        }
        return null;
    }

    /**
     * Check whether a category tag's slug content appears to be English.
     *
     * OFF tags French-language content with "en:" when a French contributor uses
     * the English input field. This heuristic detects the most common false positives
     * in OFF's French-contributed taxonomy data.
     *
     * @param tag Full tag including "en:" prefix
     * @return false if slug is detectably non-English, true otherwise
     */
    private static boolean isLikelyEnglishTag(String tag) {
        if (tag == null) return false;
        String slug = tag.startsWith("en:") ? tag.substring(3) : tag;

        // Non-ASCII characters = not English
        for (char c : slug.toCharArray()) {
            if (c > 127) return false;
        }

        // Known French root words that appear in OFF taxonomy tags
        String[] frenchRoots = {
                "cereale", "cereales", "petale", "petales", "aliment", "aliments",
                "boisson", "boissons", "vegetaux", "legume", "legumes",
                "petit-dejeuner", "dejeuner", "produit", "produits",
                "pate", "pates", "tartiner", "noisette", "noisettes",
                "extrudee", "extrudees", "enrichie", "enrichies",
                "derive", "derives", "pomme", "pommes"
        };

        for (String root : frenchRoots) {
            if (slug.contains(root)) return false;
        }

        return true;
    }
}

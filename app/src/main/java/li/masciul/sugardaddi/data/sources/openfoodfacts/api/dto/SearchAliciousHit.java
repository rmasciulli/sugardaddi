package li.masciul.sugardaddi.data.sources.openfoodfacts.api.dto;

import androidx.annotation.Nullable;
import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * SearchAliciousHit - one product of a search-a-licious /search response.
 *
 * Fields follow search-a-licious 2.0 (released 2026-11-24) and its Open Food
 * Facts index configuration (data/config/openfoodfacts.yml in the
 * search-a-licious repository). Only the requested fields are present
 * (SearchAliciousConstants), and a field the product does not have is
 * absent, or an empty string for names.
 *
 * WHAT CHANGED WITH 2.0 (checked on live responses, 2026-12-02):
 * - "brands" holds the brand taxonomy ids (from brands_tags), not the names:
 *   ["xx:nestle"], sometimes a raw text behind the prefix
 *   ["xx:FERRERO FRANCE COMMERCIALE"]. Read them with OffBrands.fromTags().
 * - "categories_tags" is now "categories" (same taxonomy ids, "en:...").
 * - "ecoscore_grade" is now "environmental_score_grade" (Green-Score).
 * - "ecoscore_data" (and the agribalyse category names in it) is no longer
 *   indexed.
 * - "nutriments" is declared in the configuration but comes back for no
 *   product (Ricoré, Nutella tried): not requested.
 *
 * Names: product_name (main language), product_name_en / _fr, and the generic
 * names, read in the same order as the product API (OffProductNames.pick()).
 */
public class SearchAliciousHit {

    // ========== IDENTIFICATION ==========

    /** Product barcode (EAN-13, UPC-A, etc.) - primary identifier */
    @SerializedName("code")
    private String code;

    // ========== NAMES ==========

    /** Product name in the product's main language ("" when nobody filled it) */
    @SerializedName("product_name")
    @Nullable
    private String productName;

    @SerializedName("product_name_en")
    @Nullable
    private String productNameEn;

    @SerializedName("product_name_fr")
    @Nullable
    private String productNameFr;

    /** Generic name ("Chicorée et café solubles"), main language */
    @SerializedName("generic_name")
    @Nullable
    private String genericName;

    @SerializedName("generic_name_en")
    @Nullable
    private String genericNameEn;

    @SerializedName("generic_name_fr")
    @Nullable
    private String genericNameFr;

    // ========== BRANDS AND CATEGORIES ==========

    /** Brand taxonomy ids: ["xx:nestle"]. See OffBrands.fromTags(). */
    @SerializedName("brands")
    @Nullable
    private List<String> brands;

    /**
     * Category taxonomy ids, broadest first: ["en:beverages", ...,
     * "en:instant-mix-of-chicory-and-coffee-powder"]. "categories_tags" before
     * search-a-licious 2.0.
     */
    @SerializedName("categories")
    @Nullable
    private List<String> categories;

    // ========== IMAGES ==========

    /** Main product image URL (full size) */
    @SerializedName("image_url")
    @Nullable
    private String imageUrl;

    /** Front image URL (preferred display image) */
    @SerializedName("image_front_url")
    @Nullable
    private String imageFrontUrl;

    /** Small front image URL - recommended for list views. */
    @SerializedName("image_front_small_url")
    @Nullable
    private String imageFrontSmallUrl;

    /** Small image URL (fallback if front image unavailable) */
    @SerializedName("image_small_url")
    @Nullable
    private String imageSmallUrl;

    // ========== SCORES ==========

    /**
     * Nutri-Score grade: a, b, c, d, e (lowercase). "nutrition_grades" (plural)
     * here, "nutrition_grade" in the product API.
     */
    @SerializedName("nutrition_grades")
    @Nullable
    private String nutritionGrades;

    /**
     * Green-Score (formerly Eco-Score) grade: a+ to f, or "unknown".
     * "ecoscore_grade" before search-a-licious 2.0; the product API still
     * calls it ecoscore_grade.
     */
    @SerializedName("environmental_score_grade")
    @Nullable
    private String environmentalScoreGrade;

    /** NOVA group: 1, 2, 3, or 4 (4 = ultra-processed). */
    @SerializedName("nova_group")
    @Nullable
    private Integer novaGroup;

    // ========== METADATA ==========

    /** Package quantity as written: "400 g", "1 L". Not a serving size. */
    @SerializedName("quantity")
    @Nullable
    private String quantity;

    /** Data completeness score (0.0 to 1.0). */
    @SerializedName("completeness")
    @Nullable
    private Double completeness;

    /** Elasticsearch relevance score for this search query. */
    @SerializedName("_score")
    @Nullable
    private Double score;

    // ========== CONSTRUCTORS ==========

    /** Default constructor required by Gson */
    public SearchAliciousHit() {}

    // ========== GETTERS ==========

    public String getCode() { return code; }
    @Nullable public String getProductName() { return productName; }
    @Nullable public String getProductNameEn() { return productNameEn; }
    @Nullable public String getProductNameFr() { return productNameFr; }
    @Nullable public String getGenericName() { return genericName; }
    @Nullable public String getGenericNameEn() { return genericNameEn; }
    @Nullable public String getGenericNameFr() { return genericNameFr; }
    @Nullable public List<String> getBrands() { return brands; }
    @Nullable public List<String> getCategories() { return categories; }
    @Nullable public String getImageUrl() { return imageUrl; }
    @Nullable public String getImageFrontUrl() { return imageFrontUrl; }
    @Nullable public String getImageFrontSmallUrl() { return imageFrontSmallUrl; }
    @Nullable public String getImageSmallUrl() { return imageSmallUrl; }
    @Nullable public String getNutritionGrades() { return nutritionGrades; }
    @Nullable public String getEnvironmentalScoreGrade() { return environmentalScoreGrade; }
    @Nullable public Integer getNovaGroup() { return novaGroup; }
    @Nullable public String getQuantity() { return quantity; }
    @Nullable public Double getCompleteness() { return completeness; }
    @Nullable public Double getScore() { return score; }

    // ========== SETTERS ==========

    public void setCode(String code) { this.code = code; }
    public void setProductName(String productName) { this.productName = productName; }
    public void setProductNameEn(String productNameEn) { this.productNameEn = productNameEn; }
    public void setProductNameFr(String productNameFr) { this.productNameFr = productNameFr; }
    public void setGenericName(String genericName) { this.genericName = genericName; }
    public void setGenericNameEn(String genericNameEn) { this.genericNameEn = genericNameEn; }
    public void setGenericNameFr(String genericNameFr) { this.genericNameFr = genericNameFr; }
    public void setBrands(List<String> brands) { this.brands = brands; }
    public void setCategories(List<String> categories) { this.categories = categories; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public void setImageFrontUrl(String imageFrontUrl) { this.imageFrontUrl = imageFrontUrl; }
    public void setImageFrontSmallUrl(String imageFrontSmallUrl) { this.imageFrontSmallUrl = imageFrontSmallUrl; }
    public void setImageSmallUrl(String imageSmallUrl) { this.imageSmallUrl = imageSmallUrl; }
    public void setNutritionGrades(String nutritionGrades) { this.nutritionGrades = nutritionGrades; }
    public void setEnvironmentalScoreGrade(String grade) { this.environmentalScoreGrade = grade; }
    public void setNovaGroup(Integer novaGroup) { this.novaGroup = novaGroup; }
    public void setQuantity(String quantity) { this.quantity = quantity; }
    public void setCompleteness(Double completeness) { this.completeness = completeness; }
    public void setScore(Double score) { this.score = score; }

    // ========== OBJECT METHODS ==========

    @Override
    public String toString() {
        return String.format(
                "SearchAliciousHit{code='%s', name='%s', brands=%s, completeness=%.2f}",
                code, productName, brands,
                completeness != null ? completeness : 0.0);
    }
}

package li.masciul.sugardaddi.data.sources.fatsecret.mappers;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import li.masciul.sugardaddi.core.enums.DataConfidence;
import li.masciul.sugardaddi.core.enums.DataSourceType;
import li.masciul.sugardaddi.core.enums.NutritionBasis;
import li.masciul.sugardaddi.core.enums.Unit;
import li.masciul.sugardaddi.core.models.FoodPortion;
import li.masciul.sugardaddi.core.models.FoodProduct;
import li.masciul.sugardaddi.core.models.Nutrition;
import li.masciul.sugardaddi.core.models.Recipe;
import li.masciul.sugardaddi.core.models.ServingSize;
import li.masciul.sugardaddi.core.models.SourceIdentifier;
import li.masciul.sugardaddi.core.utils.ProductUrlBuilder;
import li.masciul.sugardaddi.core.utils.RecipeUrlBuilder;
import li.masciul.sugardaddi.data.sources.fatsecret.api.dto.FoodGetResponse;
import li.masciul.sugardaddi.data.sources.fatsecret.api.dto.FoodSearchResponse;
import li.masciul.sugardaddi.data.sources.fatsecret.api.dto.RecipeGetResponse;
import li.masciul.sugardaddi.data.sources.fatsecret.api.dto.RecipeSearchResponse;

/**
 * FatSecretMapper - Maps FatSecret DTOs to FoodProduct/Recipe domain models.
 *
 * FOUR MAPPING PATHS
 * ===================
 * 1. mapFoodSearchResponse() - from foods/search, either v1 or v5
 *    depending on which glucogate's self-learned fallback served (see
 *    FoodSearchResponse's own Javadoc for both shapes). v1 has no
 *    structured nutrition - only a formatted summary string
 *    (food_description), turned into a best-effort ESTIMATED-tier value
 *    by parseFoodDescriptionNutrition() below. v5 carries a real,
 *    structured servings array identical to food/v5's detail response -
 *    normalized via the same mapFoodServings() used for food.get, DECLARED
 *    tier, no regex involved. Either way the app never needs to know or
 *    care which version actually answered - both paths produce a
 *    FoodProduct with whatever nutrition confidence the source actually
 *    supports.
 * 2. mapFoodDetail() - comprehensive, from food/v5. Real structured
 *    nutrition, normalized to per-100g.
 * 3. mapRecipeSearchResponse() - lightweight, from recipes/search/v3.
 *    Partial nutrition (calories/carbs/protein/fat only) IS available and
 *    structured here, unlike food search - populated, matching
 *    USDAMapper's search-result pattern.
 * 4. mapRecipeDetail() - comprehensive, from recipe/v2. Full nutrition,
 *    normalized to per-100g via gramsPerPortion.
 *
 * UNIT CONVENTIONS
 * ================
 * Sodium/calcium/iron/potassium/cholesterol map directly with NO unit
 * conversion - FatSecret documents these as milligrams natively, matching
 * Nutrition's own "mg per 100g/ml" field convention exactly (same
 * convention Ciqual's mapper already uses correctly - see the separate
 * fix needed in USDAMapper, which incorrectly divides by 1000).
 *
 * recipe.get's vitamin_a/vitamin_c/calcium/iron are %DV, NOT the same unit
 * as food.get's absolute values despite sharing field names - left null
 * here pending confirmation of which daily-value reference FatSecret uses
 * (pre-2016 vs current FDA values differ meaningfully for some of these).
 */
public final class FatSecretMapper {

    private static final String TAG = "FatSecretMapper";

    // ========================================================================
    // FOOD: SEARCH RESPONSE → LIST<FOODPRODUCT>
    // ========================================================================

    @NonNull
    public static List<FoodProduct> mapFoodSearchResponse(
            @Nullable FoodSearchResponse response,
            @NonNull String language) {

        List<FoodProduct> results = new ArrayList<>();
        List<FoodSearchResponse.FoodSearchResult> foodList =
                response != null ? response.getFoodList() : null;
        if (foodList == null) {
            return results;
        }

        for (FoodSearchResponse.FoodSearchResult food : foodList) {
            FoodProduct product = mapFoodSearchResult(food, language);
            if (product != null) results.add(product);
        }

        Log.d(TAG, "Mapped " + results.size() + "/" + foodList.size()
                + " food search results");

        return results;
    }

    @Nullable
    public static FoodProduct mapFoodSearchResult(
            @NonNull FoodSearchResponse.FoodSearchResult food,
            @NonNull String language) {

        if (food.foodName == null || food.foodName.trim().isEmpty()) {
            return null;
        }

        FoodProduct product = new FoodProduct();

        String foodIdStr = String.valueOf(food.foodId);
        product.setOriginalId(foodIdStr);
        product.setSourceIdentifier(new SourceIdentifier(DataSourceType.FATSECRET.getId(), foodIdStr));
        product.setDataSource(DataSourceType.FATSECRET);
        String sourceUrl = ProductUrlBuilder.resolveUrl(product.getSourceIdentifier(), food.foodUrl);
        if (sourceUrl != null) {
            product.setSourceUrl(sourceUrl, language);
        }

        product.setName(food.foodName.trim(), language);

        // Brand is stored separately (FoodProduct.brand - the same field OFF
        // already populates and DefaultProductDetailRenderer/SearchDelegate
        // already display), not prefixed onto the name. Available on search
        // results too, unlike rating.
        if (food.brandName != null && !food.brandName.trim().isEmpty()) {
            product.setBrand(food.brandName.trim(), language);
        }

        // categoriesText/imageUrl/thumbnailUrl are the exact same fields
        // OFF already populates and DefaultProductDetailRenderer/
        // SearchDelegate already display - no new UI needed for either.
        String subCategories = mapSubCategoriesText(food.foodSubCategories);
        if (subCategories != null) {
            product.setCategoriesText(subCategories, language);
        }
        applyImages(product, food.foodImages);

        // v5 shape: real, structured servings, same normalization as
        // food/v5's own detail response - DECLARED tier, no parsing
        // involved. v1 shape: no servings at all, fall back to the
        // best-effort ESTIMATED-tier parse of food_description. Exactly
        // one of these two ever has data, matching which shape actually
        // arrived - see FoodSearchResponse's Javadoc.
        if (food.servings != null && food.servings.serving != null) {
            product.setNutrition(mapFoodServings(food.servings.serving));
            applyServings(product, food.servings.serving);
        } else {
            product.setNutrition(parseFoodDescriptionNutrition(food.foodDescription));
        }

        // Without this, dataCompleteness stays at its default and every
        // FatSecret search result fails ResultPipeline's minimum-completeness
        // quality gate outright - found via 20 items in, 0 out in production.
        product.calculateCompleteness();

        return product;
    }

    /**
     * Matches FatSecret's food_description ONLY when the quantity clause is
     * an explicit gram figure - e.g. "Per 100g", "Per 212g", "Per 1034g".
     * Confirmed against real search data (not just FatSecret's docs example):
     * every Generic food expresses its quantity this way, even when not
     * literally 100g. Branded foods never do - "Per 1 bar", "Per 3 squares",
     * "Per 1 cup" have no gram equivalent anywhere in the string, so they
     * never match and are correctly left unparsed (same gap as food.get's
     * missing metric_serving_amount for these same items).
     *
     * Tolerant of the double-space-before-dash quirk seen in real responses
     * ("Per 2 squares  - Calories...").
     */
    private static final Pattern FOOD_DESCRIPTION_PATTERN = Pattern.compile(
            "^Per\\s+(\\d+(?:\\.\\d+)?)g\\s*-\\s*" +
                    "Calories:\\s*(\\d+(?:\\.\\d+)?)kcal\\s*\\|\\s*" +
                    "Fat:\\s*(\\d+(?:\\.\\d+)?)g\\s*\\|\\s*" +
                    "Carbs:\\s*(\\d+(?:\\.\\d+)?)g\\s*\\|\\s*" +
                    "Protein:\\s*(\\d+(?:\\.\\d+)?)g",
            Pattern.CASE_INSENSITIVE);

    /**
     * Best-effort nutrition estimate from a search result's food_description,
     * scaled to per-100g. Returns null when the quantity clause isn't an
     * explicit gram figure - see FOOD_DESCRIPTION_PATTERN's Javadoc. This is
     * a preview only: opening the item still calls mapFoodDetail(), whose
     * own (independent, more complete when available) nutrition replaces
     * this the moment the detail screen loads.
     */
    @Nullable
    private static Nutrition parseFoodDescriptionNutrition(@Nullable String description) {
        if (description == null) return null;
        Matcher m = FOOD_DESCRIPTION_PATTERN.matcher(description.trim());
        if (!m.find()) return null;

        double grams = Double.parseDouble(m.group(1));
        if (grams <= 0) return null;
        double scale = 100.0 / grams;

        Nutrition n = new Nutrition();
        n.setBasis(NutritionBasis.PER_100G);
        n.setEnergyKcal(Double.parseDouble(m.group(2)) * scale);
        n.setEnergyKj(kjFromKcal(n.getEnergyKcal()));
        n.setFat(Double.parseDouble(m.group(3)) * scale);
        n.setCarbohydrates(Double.parseDouble(m.group(4)) * scale);
        n.setProteins(Double.parseDouble(m.group(5)) * scale);
        // Parsed from a formatted summary string and linearly scaled, not a
        // lab measurement or the source's own declared per-100g figure -
        // ESTIMATED is the honest tier here.
        n.setDataConfidence(DataConfidence.ESTIMATED);
        n.setDataSource(DataSourceType.FATSECRET.getId());
        return n;
    }


    // ========================================================================
    // FOOD: DETAIL → FOODPRODUCT
    // ========================================================================

    @Nullable
    public static FoodProduct mapFoodDetail(
            @NonNull FoodGetResponse.FoodDetail detail,
            @NonNull String language) {

        if (detail.foodName == null || detail.foodName.trim().isEmpty()) {
            Log.w(TAG, "Invalid FoodGetResponse.FoodDetail - foodId=" + detail.foodId);
            return null;
        }

        FoodProduct product = new FoodProduct();

        String foodIdStr = String.valueOf(detail.foodId);
        product.setOriginalId(foodIdStr);
        product.setSourceIdentifier(new SourceIdentifier(DataSourceType.FATSECRET.getId(), foodIdStr));
        product.setDataSource(DataSourceType.FATSECRET);
        String sourceUrl = ProductUrlBuilder.resolveUrl(product.getSourceIdentifier(), detail.foodUrl);
        if (sourceUrl != null) {
            product.setSourceUrl(sourceUrl, language);
        }

        product.setName(detail.foodName.trim(), language);

        // See mapFoodSearchResult() for the rationale.
        if (detail.brandName != null && !detail.brandName.trim().isEmpty()) {
            product.setBrand(detail.brandName.trim(), language);
        }

        // See mapFoodSearchResult() for the rationale.
        String subCategories = mapSubCategoriesText(detail.foodSubCategories);
        if (subCategories != null) {
            product.setCategoriesText(subCategories, language);
        }
        applyImages(product, detail.foodImages);

        List<FoodGetResponse.FoodServing> servings =
                detail.servings != null ? detail.servings.serving : null;
        Nutrition nutrition = mapFoodServings(servings);
        if (nutrition != null) {
            product.setNutrition(nutrition);
        }
        applyServings(product, servings);

        return product;
    }

    /**
     * Select the serving that defines the stored per-100 values, normalize
     * it, and attach a density when the source makes one derivable.
     *
     * STORAGE RULE: always per-100g when the source gives ANY gram-based
     * serving. Scaling a gram serving to 100 g is a plain proportion of the
     * source's own declared values - no density involved - so stored values
     * are never converted between units. Preferring ml for drinks is a
     * display decision, made in the UI from the density stored here.
     *
     * Preference order:
     * 1. Exactly 100 g - no scaling. FatSecret often provides this as a
     *    synthetic serving_id=0 for "Brand" foods.
     * 2. Any other gram-based serving, scaled by 100/metricServingAmount.
     * 3. Exactly 100 ml - only when there is no gram data at all, stored
     *    as honest per-100ml values.
     * 4. None (only oz or unmeasured servings) - null rather than guess.
     */
    @Nullable
    private static Nutrition mapFoodServings(@Nullable List<FoodGetResponse.FoodServing> servings) {
        if (servings == null || servings.isEmpty()) {
            return null;
        }

        FoodGetResponse.FoodServing chosen = findExactServing(servings, "g");
        double scale = 1.0;

        if (chosen == null) {
            for (FoodGetResponse.FoodServing s : servings) {
                if (s.metricServingAmount != null && s.metricServingAmount > 0
                        && "g".equalsIgnoreCase(s.metricServingUnit)) {
                    chosen = s;
                    scale = 100.0 / s.metricServingAmount;
                    break;
                }
            }
        }

        if (chosen == null) {
            chosen = findExactServing(servings, "ml");
        }

        if (chosen == null) {
            Log.w(TAG, "No gram/ml-based serving found - cannot normalize to per-100g");
            return null;
        }

        Nutrition n = new Nutrition();
        // Basis follows the unit the chosen serving was expressed in: only
        // preference 3 (exact 100 ml, no gram data anywhere) yields
        // per-100ml values; every other path is gram-based.
        n.setBasis("ml".equalsIgnoreCase(chosen.metricServingUnit)
                ? NutritionBasis.PER_100ML
                : NutritionBasis.PER_100G);
        n.setEnergyKcal(scaled(chosen.calories, scale));
        n.setEnergyKj(kjFromKcal(n.getEnergyKcal()));
        n.setCarbohydrates(scaled(chosen.carbohydrate, scale));
        n.setProteins(scaled(chosen.protein, scale));
        n.setFat(scaled(chosen.fat, scale));
        n.setSaturatedFat(scaled(chosen.saturatedFat, scale));
        n.setMonounsaturatedFat(scaled(chosen.monounsaturatedFat, scale));
        n.setPolyunsaturatedFat(scaled(chosen.polyunsaturatedFat, scale));
        n.setTransFat(scaled(chosen.transFat, scale));
        n.setSugars(scaled(chosen.sugar, scale));
        n.setFiber(scaled(chosen.fiber, scale));
        // mg fields - no unit conversion, FatSecret's native unit already
        // matches Nutrition's "mg per 100g/ml" convention (only the amount
        // needs scaling to reach per-100g, same as every other field here).
        n.setCholesterol(scaled(chosen.cholesterol, scale));
        n.setSodium(scaled(chosen.sodium, scale));
        n.setPotassium(scaled(chosen.potassium, scale));
        n.setVitaminA(scaled(chosen.vitaminA, scale));
        n.setVitaminC(scaled(chosen.vitaminC, scale));
        // Micrograms in food.get v5 ("Vitamin D content in micrograms"), the
        // unit of Nutrition's vitaminD: read by the DTO but never stored before.
        n.setVitaminD(scaled(chosen.vitaminD, scale));
        n.setCalcium(scaled(chosen.calcium, scale));
        n.setIron(scaled(chosen.iron, scale));

        // FatSecret exposes no salt field - only elemental sodium. Derive
        // salt via the standard EU labeling formula (salt = sodium x 2.5)
        // when sodium is present and nothing already set salt directly.
        // sodium is mg, salt is g, hence the /1000. Same derivation as
        // USDAMapper - both are US-convention, sodium-only sources.
        if (n.getSalt() == null && n.getSodium() != null) {
            n.setSalt(n.getSodium() * 2.5 / 1000.0);
        }

        // Brand foods (e.g. McDonald's) are manufacturer-declared label
        // values; Generic foods aggregate multiple contributor sources of
        // varying rigor. Neither is independently lab-verified the way
        // Ciqual/USDA's own direct integrations are, so DECLARED rather
        // than SCIENTIFIC for all FatSecret food data.
        n.setDataConfidence(DataConfidence.DECLARED);
        n.setDataSource(DataSourceType.FATSECRET.getId());

        // Density needs a gram serving to compare against, which every
        // per-100g path above has. Same tier as the values it comes from:
        // a cross-checked ratio of two declarations by the same source.
        if (n.getBasis() == NutritionBasis.PER_100G) {
            n.setDensity(deriveDensity(chosen, servings), DataConfidence.DECLARED);
        }

        return n;
    }

    /** The serving of exactly 100 of the given unit ("g" or "ml"), or null. */
    @Nullable
    private static FoodGetResponse.FoodServing findExactServing(
            @NonNull List<FoodGetResponse.FoodServing> servings, @NonNull String unit) {
        for (FoodGetResponse.FoodServing s : servings) {
            if (s.metricServingAmount != null && s.metricServingAmount == 100.0
                    && unit.equalsIgnoreCase(s.metricServingUnit)) {
                return s;
            }
        }
        return null;
    }

    // ---- Density derivation ------------------------------------------------
    // Values below these are dominated by the source's rounding (calories
    // come as whole numbers: 60 vs 62 kcal can each be off by 0.5), so they
    // are left out of the ratio.
    private static final double DENSITY_MIN_ENERGY_KCAL = 20.0;
    private static final double DENSITY_MIN_MACRO_G = 2.0;
    /** Every usable nutrient must give a ratio within 5% of the others. */
    private static final double DENSITY_MAX_SPREAD = 0.05;
    /** Plausible foods: whipped toppings (~0.2) to honey/syrups (~1.4). */
    private static final double DENSITY_MIN = 0.2;
    private static final double DENSITY_MAX = 2.0;

    /**
     * Grams per ml, from the gram serving that defined the stored values and
     * one ml serving of the same food. For each nutrient present in both:
     *
     *   density = (value per ml) / (value per g)
     *           = (N_ml / A_ml) / (N_g / A_g)
     *
     * e.g. whole milk: 100 g = 60 kcal, 100 ml = 62 kcal -> 1.033 g/ml.
     *
     * Accepted only if at least two nutrients clear the rounding thresholds,
     * all their ratios agree within DENSITY_MAX_SPREAD, and the result is
     * physically plausible. Agreement is what separates a real density from
     * an ml serving describing a different state of the food (a "1 cup,
     * prepared" serving next to the dry powder's 100 g would be rejected by
     * the plausibility range). Returns the median ratio, or null.
     */
    @Nullable
    private static Double deriveDensity(@NonNull FoodGetResponse.FoodServing gram,
                                        @NonNull List<FoodGetResponse.FoodServing> servings) {
        FoodGetResponse.FoodServing ml = pickMlServing(servings);
        if (ml == null) return null;

        List<Double> ratios = new ArrayList<>();
        addDensityRatio(ratios, gram, ml, gram.calories, ml.calories, DENSITY_MIN_ENERGY_KCAL);
        addDensityRatio(ratios, gram, ml, gram.carbohydrate, ml.carbohydrate, DENSITY_MIN_MACRO_G);
        addDensityRatio(ratios, gram, ml, gram.protein, ml.protein, DENSITY_MIN_MACRO_G);
        addDensityRatio(ratios, gram, ml, gram.fat, ml.fat, DENSITY_MIN_MACRO_G);
        addDensityRatio(ratios, gram, ml, gram.sugar, ml.sugar, DENSITY_MIN_MACRO_G);
        if (ratios.size() < 2) return null;

        java.util.Collections.sort(ratios);
        double lowest = ratios.get(0);
        double highest = ratios.get(ratios.size() - 1);
        if (highest - lowest > DENSITY_MAX_SPREAD * lowest) {
            Log.d(TAG, "Density rejected - nutrients disagree: " + ratios);
            return null;
        }

        int mid = ratios.size() / 2;
        double median = (ratios.size() % 2 == 1)
                ? ratios.get(mid)
                : (ratios.get(mid - 1) + ratios.get(mid)) / 2.0;
        if (median < DENSITY_MIN || median > DENSITY_MAX) {
            Log.d(TAG, "Density rejected - implausible: " + median + " g/ml");
            return null;
        }

        Log.d(TAG, "Density derived: " + median + " g/ml from " + ratios.size() + " nutrients");
        return median;
    }

    /**
     * The ml serving to pair with the gram one: exactly 100 ml when present,
     * otherwise the largest ml serving (bigger values, smaller relative
     * rounding error). Null when the source gives no measured ml serving.
     */
    @Nullable
    private static FoodGetResponse.FoodServing pickMlServing(
            @NonNull List<FoodGetResponse.FoodServing> servings) {
        FoodGetResponse.FoodServing exact = findExactServing(servings, "ml");
        if (exact != null) return exact;

        FoodGetResponse.FoodServing largest = null;
        for (FoodGetResponse.FoodServing s : servings) {
            if (s.metricServingAmount != null && s.metricServingAmount > 0
                    && "ml".equalsIgnoreCase(s.metricServingUnit)
                    && (largest == null || s.metricServingAmount > largest.metricServingAmount)) {
                largest = s;
            }
        }
        return largest;
    }

    /** Adds one nutrient's g/ml ratio when both values clear the threshold. */
    private static void addDensityRatio(@NonNull List<Double> ratios,
                                        @NonNull FoodGetResponse.FoodServing gram,
                                        @NonNull FoodGetResponse.FoodServing ml,
                                        @Nullable Double gramValue,
                                        @Nullable Double mlValue,
                                        double minimum) {
        if (gramValue == null || mlValue == null
                || gramValue < minimum || mlValue < minimum) {
            return;
        }
        double perGram = gramValue / gram.metricServingAmount;
        double perMl = mlValue / ml.metricServingAmount;
        ratios.add(perMl / perGram);
    }

    /**
     * Set the serving list and the typical serving, both decided against the
     * basis of the nutrition just built from the same servings. Must run
     * after setNutrition(): no nutrition means no basis to check units
     * against, so nothing is set (the item then simply has no servings, as
     * before this list existed).
     */
    private static void applyServings(@NonNull FoodProduct product,
                                      @Nullable List<FoodGetResponse.FoodServing> servings) {
        Nutrition nutrition = product.getNutrition();
        if (nutrition == null || servings == null || servings.isEmpty()) return;

        NutritionBasis basis = nutrition.getBasis();
        boolean bothUnits = nutrition.getDensity() != null;
        product.setServingOptions(mapServingOptions(servings, basis, bothUnits));
        product.setServingSize(pickTypicalServing(servings, basis, bothUnits));
    }

    /**
     * Every serving usable for quantity, in source order, each in its own unit
     * (g or ml).
     *
     * Kept: a metric amount above 0 whose unit is the basis unit (g for
     * per-100g values, ml for per-100ml), and, when the food has a density
     * (bothUnits), the ones in the other unit too: every serving reader
     * converts them through that density (DensityConversion), so a
     * "1 cup (240 ml)" next to per-100 g values is read as 240 ml x density.
     * Dropped:
     * - servings in the other unit when there is no density: they cannot be
     *   read in the basis unit (no g / ml conversion without a density).
     * - "oz" servings: FatSecret doesn't say whether that is a mass ounce
     *   (28.35 g) or a fluid ounce (29.57 ml).
     * - servings with no metric amount at all (e.g. a brand's "1 bar").
     */
    @NonNull
    private static List<ServingSize> mapServingOptions(
            @NonNull List<FoodGetResponse.FoodServing> servings,
            @NonNull NutritionBasis basis, boolean bothUnits) {

        List<ServingSize> options = new ArrayList<>();
        for (FoodGetResponse.FoodServing s : servings) {
            if (isUsableServing(s, basis, bothUnits)) {
                options.add(toServingSize(s));
            }
        }
        return options;
    }

    /**
     * The serving shown as "typical": FatSecret's own is_default serving when
     * it is usable, otherwise the first usable one. Its unit is also the unit
     * the food opens in (FatSecret's default for milk is "1 cup (244 g)", so
     * milk opens in grams; a "1 can (355 ml)" default opens in ml). The exact
     * 100 g / 100 ml serving never qualifies - it would only repeat the
     * label's per-100 column. Null when nothing qualifies, which leaves the
     * shared fallback amount in place (see NutritionLabelManager.defaultAmountFor()).
     */
    @Nullable
    private static ServingSize pickTypicalServing(
            @NonNull List<FoodGetResponse.FoodServing> servings,
            @NonNull NutritionBasis basis, boolean bothUnits) {

        FoodGetResponse.FoodServing firstUsable = null;
        for (FoodGetResponse.FoodServing s : servings) {
            if (!isUsableServing(s, basis, bothUnits) || s.metricServingAmount == 100.0) continue;
            if (s.isDefault != null && s.isDefault == 1) {
                return toServingSize(s);
            }
            if (firstUsable == null) firstUsable = s;
        }
        return firstUsable != null ? toServingSize(firstUsable) : null;
    }

    /**
     * Metric amount above 0, in the basis unit ("g" or "ml"), or in either of
     * the two when the food has a density.
     */
    private static boolean isUsableServing(@NonNull FoodGetResponse.FoodServing s,
                                           @NonNull NutritionBasis basis, boolean bothUnits) {
        if (s.metricServingAmount == null || s.metricServingAmount <= 0) return false;
        if (basis.getUnitLabel().equalsIgnoreCase(s.metricServingUnit)) return true;
        return bothUnits && ("g".equalsIgnoreCase(s.metricServingUnit)
                || "ml".equalsIgnoreCase(s.metricServingUnit));
    }

    /**
     * The metric amount drives every calculation; FatSecret's own wording
     * ("1 cup", "1 bar") is kept as the display text. setDescription() only
     * re-parses when quantity or unit is missing, and both are set by the
     * constructor here, so the metric values are never overwritten by it.
     */
    @NonNull
    private static ServingSize toServingSize(@NonNull FoodGetResponse.FoodServing s) {
        // Only "g" and "ml" servings get here (isUsableServing()).
        Unit unit = "ml".equalsIgnoreCase(s.metricServingUnit) ? Unit.ML : Unit.G;
        ServingSize serving = new ServingSize(s.metricServingAmount, unit);
        if (s.servingDescription != null && !s.servingDescription.trim().isEmpty()) {
            serving.setDescription(s.servingDescription.trim());
        }
        return serving;
    }

    /**
     * FatSecret's food_sub_categories is a flat list, specific-first (e.g.
     * ["Chicken Breast", "Chicken"]) - the reverse of categoriesText's own
     * expected storage order (general > specific, consumed by
     * formatBreadcrumb() in the product renderers, which takes the last
     * two segments split on " > "). Reversed here so it feeds that
     * existing display logic correctly rather than needing a second
     * FatSecret-specific formatting path.
     */
    @Nullable
    private static String mapSubCategoriesText(
            @Nullable FoodGetResponse.FoodSubCategoriesWrapper wrapper) {
        if (wrapper == null || wrapper.foodSubCategory == null || wrapper.foodSubCategory.isEmpty()) {
            return null;
        }
        List<String> reversed = new ArrayList<>(wrapper.foodSubCategory);
        java.util.Collections.reverse(reversed);
        return String.join(" > ", reversed);
    }

    /**
     * Picks the largest (1024x1024) image as the full-size imageUrl and
     * the smallest (72x72) as thumbnailUrl, matching every other source's
     * convention of a small card thumbnail distinct from the full hero
     * image. Falls back to whatever's available if the expected sizes
     * aren't all present, rather than requiring an exact match.
     */
    private static void applyImages(@NonNull FoodProduct product,
                                    @Nullable FoodGetResponse.FoodImagesWrapper wrapper) {
        if (wrapper == null || wrapper.foodImage == null || wrapper.foodImage.isEmpty()) return;

        String largest = null;
        String smallest = null;
        for (FoodGetResponse.FoodImage img : wrapper.foodImage) {
            if (img.imageUrl == null) continue;
            if (img.imageUrl.contains("_1024x1024")) largest = img.imageUrl;
            if (img.imageUrl.contains("_72x72")) smallest = img.imageUrl;
        }
        if (largest == null) largest = wrapper.foodImage.get(0).imageUrl;
        if (smallest == null) smallest = largest;

        product.setImageUrl(largest);
        product.setThumbnailUrl(smallest);
    }

    // ========================================================================
    // RECIPE: SEARCH RESPONSE → LIST<RECIPE>
    // ========================================================================

    @NonNull
    public static List<Recipe> mapRecipeSearchResponse(
            @Nullable RecipeSearchResponse response,
            @NonNull String language) {

        List<Recipe> results = new ArrayList<>();
        if (response == null || response.recipes == null || response.recipes.recipe == null) {
            return results;
        }

        for (RecipeSearchResponse.RecipeSearchResult recipe : response.recipes.recipe) {
            Recipe mapped = mapRecipeSearchResult(recipe, language);
            if (mapped != null) results.add(mapped);
        }

        Log.d(TAG, "Mapped " + results.size() + "/" + response.recipes.recipe.size()
                + " recipe search results");

        return results;
    }

    @Nullable
    public static Recipe mapRecipeSearchResult(
            @NonNull RecipeSearchResponse.RecipeSearchResult result,
            @NonNull String language) {

        if (result.recipeName == null || result.recipeName.trim().isEmpty()) {
            return null;
        }

        Recipe recipe = new Recipe();

        String recipeIdStr = String.valueOf(result.recipeId);
        recipe.setOriginalId(recipeIdStr);
        recipe.setSourceIdentifier(new SourceIdentifier(DataSourceType.FATSECRET.getId(), recipeIdStr));
        recipe.setDataSource(DataSourceType.FATSECRET);

        recipe.setName(result.recipeName.trim(), language);

        if (result.recipeDescription != null) {
            recipe.setDescription(result.recipeDescription.trim(), language);
        }

        if (result.recipeImage != null) {
            recipe.setImageUrl(result.recipeImage);
        }

        // Tags from recipe_types only - recipe_categories doesn't exist in
        // the search shape (see RecipeSearchResponse's class Javadoc: only
        // recipe_types is present here). Same lowercase convention as the
        // detail path (mapToRecipe) and TheMealDbMapper.
        if (result.recipeTypes != null && result.recipeTypes.recipeType != null) {
            java.util.Set<String> tags = new java.util.HashSet<>();
            for (String type : result.recipeTypes.recipeType) {
                if (type != null && !type.trim().isEmpty()) {
                    tags.add(type.trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
            if (!tags.isEmpty()) {
                recipe.setTags(tags);
            }
        }

        // recipe_nutrition is deliberately NOT mapped. The docs omit its
        // basis, but the endpoint's own sort options ("caloriesPerServing
        // Ascending/Descending") and the numbers in the docs' example
        // confirm the values are PER SERVING - not per 100 of anything -
        // and the search response carries no grams_per_portion to
        // normalize with. Storing them would plant per-serving numbers in
        // a per-100 model with no truthful NutritionBasis to declare.
        // Real per-100g nutrition arrives with the recipe/v2 detail call
        // when the user opens the recipe (see mapToRecipe). Nothing on the
        // search side consumes preview nutrition: the quality gate never
        // requires it, RecipeScorer ignores it, and no recipe search
        // delegate displays it.

        // recipes/search/v3 gives ingredient NAMES only (no quantities, no
        // directions - that's recipe/v2's job). Mark this recipe as a
        // preview so ResultPipeline waives the instructions requirement it
        // can never satisfy from search data alone (see Recipe.isPreview
        // Javadoc) - a real getRecipe() call replaces this with full detail
        // when the user actually opens it.
        recipe.setPreview(true);

        if (result.recipeIngredients != null && result.recipeIngredients.ingredient != null) {
            recipe.setPortions(mapIngredientNames(recipe, result.recipeIngredients.ingredient));
        }

        recipe.setLastUpdated(System.currentTimeMillis());
        recipe.setCreatedAt(System.currentTimeMillis());
        recipe.calculateCompleteness();

        return recipe;
    }

    /**
     * Map a bare list of ingredient name strings (recipes/search/v3's
     * ingredient shape) to FoodPortion stubs - same name-stub pattern as
     * mapRecipeIngredients() below, but for the simpler case where only a
     * name is available, no food_id/quantity/measurement.
     */
    @NonNull
    private static List<FoodPortion> mapIngredientNames(
            @NonNull Recipe recipe,
            @NonNull List<String> ingredientNames) {

        List<FoodPortion> portions = new ArrayList<>(ingredientNames.size());

        for (int i = 0; i < ingredientNames.size(); i++) {
            String ingredientName = ingredientNames.get(i);
            if (ingredientName == null || ingredientName.trim().isEmpty()) continue;

            FoodPortion portion = new FoodPortion(
                    "FOOD_PRODUCT",
                    ingredientName.trim(),
                    new ServingSize()
            );
            portion.setOrderIndex(i);
            portion.setEstimated(true);
            portion.setParentType("RECIPE");
            portion.setParentId(recipe.getId());

            portions.add(portion);
        }

        return portions;
    }

    // ========================================================================
    // RECIPE: DETAIL → RECIPE
    // ========================================================================

    @Nullable
    public static Recipe mapRecipeDetail(
            @NonNull RecipeGetResponse.RecipeDetail detail,
            @NonNull String language) {

        if (detail.recipeName == null || detail.recipeName.trim().isEmpty()) {
            Log.w(TAG, "Invalid RecipeGetResponse.RecipeDetail - recipeId=" + detail.recipeId);
            return null;
        }

        Recipe recipe = new Recipe();

        String recipeIdStr = String.valueOf(detail.recipeId);
        recipe.setOriginalId(recipeIdStr);
        recipe.setSourceIdentifier(new SourceIdentifier(DataSourceType.FATSECRET.getId(), recipeIdStr));
        recipe.setDataSource(DataSourceType.FATSECRET);
        String sourceUrl = RecipeUrlBuilder.resolveUrl(recipe.getSourceIdentifier(), detail.recipeUrl);
        if (sourceUrl != null) {
            recipe.setSourceUrl(sourceUrl, language);
        }

        recipe.setName(detail.recipeName.trim(), language);
        if (detail.recipeDescription != null) {
            recipe.setDescription(detail.recipeDescription.trim(), language);
        }
        if (detail.numberOfServings != null) {
            recipe.setServings(detail.numberOfServings.intValue());
        }
        if (detail.preparationTimeMin != null) {
            recipe.setPrepTimeMinutes(detail.preparationTimeMin);
        }
        if (detail.cookingTimeMin != null) {
            recipe.setCookTimeMinutes(detail.cookingTimeMin);
        }

        // Star rating - detail-only (recipes.search never carries it). No
        // rating_count exists anywhere in FatSecret's schema, so
        // Recipe.ratingCount stays at its default (0); the UI must not
        // imply a review count that was never provided.
        if (detail.rating != null && detail.rating > 0) {
            recipe.setRating(detail.rating.floatValue());
        }

        // Tags from both recipe_types (small, curated - "Dessert",
        // "Beverage") and recipe_categories (rich, up to a dozen+ - "Low
        // Calorie", "Weight Watchers Points"). Lowercase storage, matching
        // TheMealDbMapper's own convention - display-side capitalization
        // happens in the renderer, same as MealDB/CocktailDB's cards.
        java.util.Set<String> tags = new java.util.HashSet<>();

        if (detail.recipeTypes != null && detail.recipeTypes.recipeType != null) {
            for (String type : detail.recipeTypes.recipeType) {
                if (type != null && !type.trim().isEmpty()) {
                    tags.add(type.trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
        }

        if (detail.recipeCategories != null && detail.recipeCategories.recipeCategory != null) {
            for (RecipeGetResponse.RecipeCategory category : detail.recipeCategories.recipeCategory) {
                if (category.recipeCategoryName != null && !category.recipeCategoryName.trim().isEmpty()) {
                    tags.add(category.recipeCategoryName.trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
        }

        if (!tags.isEmpty()) {
            recipe.setTags(tags);
        }

        if (detail.recipeImages != null && detail.recipeImages.recipeImage != null
                && !detail.recipeImages.recipeImage.isEmpty()) {
            recipe.setImageUrl(detail.recipeImages.recipeImage.get(0));
        }

        // ── Directions → single instructions text ──────────────────────────
        if (detail.directions != null && detail.directions.direction != null
                && !detail.directions.direction.isEmpty()) {
            StringBuilder instructions = new StringBuilder();
            for (RecipeGetResponse.RecipeDirection d : detail.directions.direction) {
                if (d.directionDescription == null) continue;
                if (instructions.length() > 0) instructions.append("\n\n");
                instructions.append(d.directionNumber).append(". ").append(d.directionDescription);
            }
            if (instructions.length() > 0) {
                recipe.setInstructions(instructions.toString(), language);
            }
        }

        // ── Ingredients → FoodPortion stubs (same pattern as TheMealDbMapper)
        if (detail.ingredients != null && detail.ingredients.ingredient != null) {
            recipe.setPortions(mapRecipeIngredients(recipe, detail.ingredients.ingredient));
        }

        // ── Portion weight → ServingSize ────────────────────────────────────
        // Persisted with the recipe (RecipeEntity.servingSize) and used by the
        // detail screen as the smart default amount for the nutrition label.
        // Set independently of the nutrition block below: the portion weight
        // is valid on its own even when servingSizes is missing and per-100g
        // normalization is impossible.
        if (detail.gramsPerPortion != null && detail.gramsPerPortion > 0) {
            ServingSize portion = new ServingSize(detail.gramsPerPortion, Unit.G);
            recipe.setServingSize(portion);
            // recipe.get has one portion, not a list. Exposed as a one-entry
            // serving list anyway, so products and recipes read servings the
            // same way.
            recipe.setServingOptions(java.util.Collections.singletonList(portion));
        }

        // ── Nutrition, normalized via gramsPerPortion ───────────────────────
        if (detail.servingSizes != null && detail.servingSizes.serving != null
                && detail.gramsPerPortion != null && detail.gramsPerPortion > 0) {
            Nutrition nutrition = mapRecipeServing(detail.servingSizes.serving, detail.gramsPerPortion);
            if (nutrition != null) {
                recipe.setNutrition(nutrition);
            }
        } else {
            Log.w(TAG, "Missing servingSizes or gramsPerPortion for recipe "
                    + detail.recipeId + " - cannot normalize nutrition to per-100g");
        }

        recipe.setLastUpdated(System.currentTimeMillis());
        recipe.setCreatedAt(System.currentTimeMillis());
        recipe.calculateCompleteness();

        return recipe;
    }

    /**
     * Normalize recipe.get's per-serving nutrition to per-100g using
     * gramsPerPortion. vitamin_a/vitamin_c/calcium/iron are deliberately
     * NOT mapped - see class Javadoc for why.
     */
    @Nullable
    private static Nutrition mapRecipeServing(
            @NonNull RecipeGetResponse.ServingNutrition serving,
            double gramsPerPortion) {

        double scale = 100.0 / gramsPerPortion;

        Nutrition n = new Nutrition();
        // Normalized by grams_per_portion - per-100g by construction.
        // Explicit (despite matching the default) because this is the
        // normalization site where the basis is actually decided.
        n.setBasis(NutritionBasis.PER_100G);
        n.setEnergyKcal(scaled(serving.calories, scale));
        n.setEnergyKj(kjFromKcal(n.getEnergyKcal()));
        n.setCarbohydrates(scaled(serving.carbohydrate, scale));
        n.setProteins(scaled(serving.protein, scale));
        n.setFat(scaled(serving.fat, scale));
        n.setSaturatedFat(scaled(serving.saturatedFat, scale));
        n.setMonounsaturatedFat(scaled(serving.monounsaturatedFat, scale));
        n.setPolyunsaturatedFat(scaled(serving.polyunsaturatedFat, scale));
        n.setTransFat(scaled(serving.transFat, scale));
        n.setSugars(scaled(serving.sugar, scale));
        n.setFiber(scaled(serving.fiber, scale));
        n.setCholesterol(scaled(serving.cholesterol, scale));
        n.setSodium(scaled(serving.sodium, scale));
        n.setPotassium(scaled(serving.potassium, scale));

        // vitaminAPercentDv/vitaminCPercentDv/calciumPercentDv/ironPercentDv
        // intentionally not mapped. They are %DV, not absolute values, and
        // FatSecret does not document which FDA reference table the
        // percentages are computed against (pre-2016 and current tables
        // differ by 30-50% for calcium/vitamin C; vitamin A even changed
        // unit, IU vs mcg RAE). Converting on a guessed table would produce
        // plausible-looking but unverifiable numbers. The correct future
        // path is ingredient resolution via food.get (ingredients carry
        // real food_ids), which yields true absolute values - see
        // mapRecipeIngredients().

        // Salt derived from sodium (salt = sodium x 2.5, mg to g) - same
        // rationale as the food path above: FatSecret has no salt field.
        if (n.getSalt() == null && n.getSodium() != null) {
            n.setSalt(n.getSodium() * 2.5 / 1000.0);
        }

        n.setDataConfidence(DataConfidence.COMPUTED);
        n.setDataSource(DataSourceType.FATSECRET.getId());

        return n;
    }

    /**
     * Map recipe.get's ingredient list to FoodPortion stubs - same pattern
     * as TheMealDbMapper.mapIngredients(): itemId = food name (display
     * fallback), foodProduct left unresolved. Unlike TheMealDB, FatSecret
     * ingredients DO carry a real foodId - a future ingredient-resolution
     * pass could look these up directly via food/v5 instead of just
     * displaying the name, but that's not implemented here.
     */
    @NonNull
    private static List<FoodPortion> mapRecipeIngredients(
            @NonNull Recipe recipe,
            @NonNull List<RecipeGetResponse.RecipeIngredient> ingredients) {

        List<FoodPortion> portions = new ArrayList<>(ingredients.size());

        for (int i = 0; i < ingredients.size(); i++) {
            RecipeGetResponse.RecipeIngredient ingredient = ingredients.get(i);
            if (ingredient.foodName == null || ingredient.foodName.trim().isEmpty()) continue;

            ServingSize serving;
            if (ingredient.numberOfUnits != null && ingredient.measurementDescription != null) {
                serving = new ServingSize(ingredient.numberOfUnits + " " + ingredient.measurementDescription);
            } else if (ingredient.ingredientDescription != null) {
                serving = new ServingSize(ingredient.ingredientDescription);
            } else {
                serving = new ServingSize();
            }

            FoodPortion portion = new FoodPortion(
                    "FOOD_PRODUCT",
                    ingredient.foodName,
                    serving
            );
            portion.setOrderIndex(i);
            portion.setEstimated(true);
            portion.setParentType("RECIPE");
            portion.setParentId(recipe.getId());

            portions.add(portion);
        }

        return portions;
    }

    // ========================================================================
    // HELPERS
    // ========================================================================

    @Nullable
    private static Double scaled(@Nullable Double value, double scale) {
        return value != null ? value * scale : null;
    }

    /**
     * FatSecret gives energy in kcal only. kJ is derived with the standard
     * factor (1 kcal = 4.184 kJ), as OpenFoodFactsMapper does when a product
     * declares only one of the two, so the label never shows an empty kJ row
     * next to a known kcal value.
     */
    @Nullable
    private static Double kjFromKcal(@Nullable Double kcal) {
        return kcal != null ? kcal * 4.184 : null;
    }

    private FatSecretMapper() {
        throw new UnsupportedOperationException("FatSecretMapper is a utility class");
    }
}
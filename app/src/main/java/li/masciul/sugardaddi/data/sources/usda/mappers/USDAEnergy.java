package li.masciul.sugardaddi.data.sources.usda.mappers;

import androidx.annotation.Nullable;

/**
 * USDAEnergy - energy for the USDA foods that come without any.
 *
 * Some Foundation foods have no energy value at all (no 1008, 2047 or 2048).
 * Decided with Romain on 2026-11-30: compute it from the food's own measured
 * macronutrients, with USDA's own Atwater general factors (the method behind
 * its 2047 "Energy (Atwater General Factors)" value):
 *   protein 4 kcal/g, carbohydrate 4 kcal/g, fat 9 kcal/g, alcohol 7 kcal/g.
 *
 * ONLY WITH ALL THREE MACROS MEASURED: protein, carbohydrate and fat must all
 * be known. A missing one is unknown, not zero, so nothing is computed then:
 * olive oil 748608 and butter 790508 (no protein or carbohydrate value) keep
 * no energy. Alcohol is added when measured, ignored when unknown (most foods
 * have none and USDA rarely lists it as 0).
 *
 * Plain Java, covered by USDAEnergyTest.
 */
public final class USDAEnergy {

    /** Atwater general factors, kcal per gram (USDA nutrient 2047). */
    static final double KCAL_PER_G_PROTEIN = 4.0;
    static final double KCAL_PER_G_CARBOHYDRATE = 4.0;
    static final double KCAL_PER_G_FAT = 9.0;
    static final double KCAL_PER_G_ALCOHOL = 7.0;

    /** Thermochemical calorie: 1 kcal = 4.184 kJ. */
    public static final double KJ_PER_KCAL = 4.184;

    private USDAEnergy() {
        // Static helpers only
    }

    /**
     * kcal per 100 g from macronutrients in g per 100 g.
     *
     * @return null unless protein, carbohydrate and fat are all known
     */
    @Nullable
    public static Double kcalFromMacros(@Nullable Double protein, @Nullable Double carbohydrate,
                                        @Nullable Double fat, @Nullable Double alcohol) {
        if (protein == null || carbohydrate == null || fat == null) return null;
        double kcal = protein * KCAL_PER_G_PROTEIN
                + carbohydrate * KCAL_PER_G_CARBOHYDRATE
                + fat * KCAL_PER_G_FAT;
        if (alcohol != null) kcal += alcohol * KCAL_PER_G_ALCOHOL;
        return kcal;
    }

    /** kcal from a measured kJ value, or null. */
    @Nullable
    public static Double kcalFromKj(@Nullable Double kj) {
        return kj != null ? kj / KJ_PER_KCAL : null;
    }
}

package li.masciul.sugardaddi.core.enums;

/**
 * Unit - Measurement units for serving sizes and ingredients
 *
 * Provides conversion within a kind and standardized display for all
 * measurement units used in the app.
 *
 * ONE KIND PER UNIT (Romain, 2026-11-30): a weight unit converts to grams
 * only, a volume unit to milliliters only. Going from one to the other needs
 * the food's density, which only DensityConversion applies (source-derived
 * densities, Nutrition.getDensity()). Every unit used to have both, the same
 * number, so a ml counted as a gram ("250 ml" of oil read as 250 g, a cup as
 * 240 g) wherever a serving was read without a density.
 *
 * NO INVENTED WEIGHTS: count and size units (slice, clove, bulb, head, bunch,
 * stalk, leaf, small / medium / large) have no weight of their own. They used
 * to carry averages (a slice 30 g, a medium fruit 150 g) that no source gave:
 * "1 slice" is now an amount only when the source says how much it weighs
 * (ServingSize's gram or ml equivalent).
 */
public enum Unit {

    // ========== WEIGHT UNITS ==========
    // Grams only: a weight is a volume only through a density.
    G("g", "gram", "grams", UnitType.WEIGHT, 1.0, null),
    KG("kg", "kilogram", "kilograms", UnitType.WEIGHT, 1000.0, null),
    MG("mg", "milligram", "milligrams", UnitType.WEIGHT, 0.001, null),
    CG("cg", "centigram", "centigrams", UnitType.WEIGHT, 0.01, null),
    OZ("oz", "ounce", "ounces", UnitType.WEIGHT, 28.35, null),
    LB("lb", "pound", "pounds", UnitType.WEIGHT, 453.59, null),

    // ========== VOLUME UNITS ==========
    // Milliliters only: a volume is a weight only through a density.
    ML("ml", "milliliter", "milliliters", UnitType.VOLUME, null, 1.0),
    L("l", "liter", "liters", UnitType.VOLUME, null, 1000.0),
    CL("cl", "centiliter", "centiliters", UnitType.VOLUME, null, 10.0),
    DL("dl", "deciliter", "deciliters", UnitType.VOLUME, null, 100.0),

    // ========== US VOLUME UNITS ==========
    FL_OZ("fl oz", "fluid ounce", "fluid ounces", UnitType.VOLUME, null, 29.57),
    CUP("cup", "cup", "cups", UnitType.VOLUME, null, 240.0),
    PINT("pint", "pint", "pints", UnitType.VOLUME, null, 473.18),
    QUART("quart", "quart", "quarts", UnitType.VOLUME, null, 946.35),
    GALLON("gallon", "gallon", "gallons", UnitType.VOLUME, null, 3785.41),

    // ========== COOKING UNITS ==========
    TSP("tsp", "teaspoon", "teaspoons", UnitType.VOLUME, null, 5.0),
    TBSP("tbsp", "tablespoon", "tablespoons", UnitType.VOLUME, null, 15.0),

    // ========== PIECE/COUNT UNITS ==========
    // No weight of their own: only the source's gram / ml equivalent counts.
    PIECE("piece", "piece", "pieces", UnitType.COUNT, null, null),
    SLICE("slice", "slice", "slices", UnitType.COUNT, null, null),
    SERVING("serving", "serving", "servings", UnitType.COUNT, null, null),
    PORTION("portion", "portion", "portions", UnitType.COUNT, null, null),

    // ========== FOOD-SPECIFIC UNITS ==========
    CLOVE("clove", "clove", "cloves", UnitType.COUNT, null, null),
    BULB("bulb", "bulb", "bulbs", UnitType.COUNT, null, null),
    HEAD("head", "head", "heads", UnitType.COUNT, null, null),
    BUNCH("bunch", "bunch", "bunches", UnitType.COUNT, null, null),
    STALK("stalk", "stalk", "stalks", UnitType.COUNT, null, null),
    LEAF("leaf", "leaf", "leaves", UnitType.COUNT, null, null),

    // ========== SIZE-BASED UNITS ==========
    SMALL("small", "small", "small", UnitType.SIZE, null, null),
    MEDIUM("medium", "medium", "medium", UnitType.SIZE, null, null),
    LARGE("large", "large", "large", UnitType.SIZE, null, null),

    // ========== SPECIAL UNITS ==========
    PINCH("pinch", "pinch", "pinches", UnitType.VOLUME, null, 0.3),
    DASH("dash", "dash", "dashes", UnitType.VOLUME, null, 0.6),
    DROP("drop", "drop", "drops", UnitType.VOLUME, null, 0.05),

    // ========== CUSTOM/OTHER ==========
    OTHER("other", "other", "other", UnitType.OTHER, null, null);

    private final String abbreviation;
    private final String singular;
    private final String plural;
    private final UnitType type;
    private final Double gramsEquivalent;    // Grams in 1 unit: weight units only
    private final Double mlEquivalent;       // Milliliters in 1 unit: volume units only

    Unit(String abbreviation, String singular, String plural, UnitType type,
         Double gramsEquivalent, Double mlEquivalent) {
        this.abbreviation = abbreviation;
        this.singular = singular;
        this.plural = plural;
        this.type = type;
        this.gramsEquivalent = gramsEquivalent;
        this.mlEquivalent = mlEquivalent;
    }

    // ========== GETTERS ==========

    public String getAbbreviation() { return abbreviation; }
    public String getSingular() { return singular; }
    public String getPlural() { return plural; }
    public UnitType getType() { return type; }
    public Double getGramsEquivalent() { return gramsEquivalent; }
    public Double getMlEquivalent() { return mlEquivalent; }

    // ========== DISPLAY METHODS ==========

    public String getDisplayName() {
        return singular;
    }

    public String getDisplayName(double quantity) {
        return quantity == 1.0 ? singular : plural;
    }

    // ========== CONVERSION METHODS ==========

    /**
     * Convert quantity of this unit to grams.
     *
     * @return null for anything but a weight unit (a volume needs a density:
     *         DensityConversion)
     */
    public Double convertToGrams(double quantity) {
        if (gramsEquivalent == null) {
            return null; // Cannot convert
        }
        return quantity * gramsEquivalent;
    }

    /**
     * Convert quantity of this unit to milliliters.
     *
     * @return null for anything but a volume unit (a weight needs a density:
     *         DensityConversion)
     */
    public Double convertToMilliliters(double quantity) {
        if (mlEquivalent == null) {
            return null; // Cannot convert
        }
        return quantity * mlEquivalent;
    }

    // ========== UTILITY METHODS ==========

    /**
     * Parse unit from string
     */
    public static Unit fromString(String unitStr) {
        if (unitStr == null || unitStr.trim().isEmpty()) {
            return null;
        }

        String normalized = unitStr.toLowerCase().trim();

        // Try exact matches first
        for (Unit unit : values()) {
            if (unit.abbreviation.equals(normalized) ||
                    unit.singular.equals(normalized) ||
                    unit.plural.equals(normalized)) {
                return unit;
            }
        }

        // Try common variations
        switch (normalized) {
            case "gram": case "grams": case "gr": return G;
            case "kilogram": case "kilograms": case "kilo": case "kilos": return KG;
            case "milligram": case "milligrams": case "mgs": return MG;
            case "centigram": case "centigrams": case "cgs": return CG;
            case "milliliter": case "milliliters": case "millilitre": case "millilitres": return ML;
            case "liter": case "liters": case "litre": case "litres": return L;
            case "ounce": case "ounces": return OZ;
            case "pound": case "pounds": case "lbs": return LB;
            case "fluid ounce": case "fluid ounces": case "floz": return FL_OZ;
            case "teaspoon": case "teaspoons": case "tsp.": return TSP;
            case "tablespoon": case "tablespoons": case "tbsp.": case "tbs": return TBSP;
            case "cups": return CUP;
            case "pieces": return PIECE;
            case "slices": return SLICE;
            case "servings": return SERVING;
            case "portions": return PORTION;
            default: return OTHER;
        }
    }

    /**
     * Check if this unit can be converted to weight
     */
    public boolean canConvertToWeight() {
        return gramsEquivalent != null;
    }

    /**
     * Check if this unit can be converted to volume
     */
    public boolean canConvertToVolume() {
        return mlEquivalent != null;
    }

    /**
     * Check if this unit is metric
     */
    public boolean isMetric() {
        return this == G || this == KG || this == MG || this == CG ||
                this == ML || this == L || this == CL || this == DL;
    }

    /**
     * Check if this unit is imperial/US
     */
    public boolean isImperial() {
        return this == OZ || this == LB || this == FL_OZ || this == CUP ||
                this == PINT || this == QUART || this == GALLON;
    }

    /**
     * Get all units of a specific type
     */
    public static Unit[] getUnitsOfType(UnitType type) {
        return java.util.Arrays.stream(values())
                .filter(unit -> unit.type == type)
                .toArray(Unit[]::new);
    }

    @Override
    public String toString() {
        return singular;
    }

    // ========== UNIT TYPE ENUM ==========

    public enum UnitType {
        WEIGHT("Weight"),
        VOLUME("Volume"),
        COUNT("Count"),
        SIZE("Size"),
        OTHER("Other");

        private final String displayName;

        UnitType(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }
}
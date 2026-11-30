package li.masciul.sugardaddi.utils.category;

/**
 * CategoryCleaner - text helpers for category and brand names.
 *
 * Only capitalizeWords() is left (OFF search cards, brand line). The category
 * parsing methods (parseHierarchy(), cleanHierarchy(), getMostSpecificCategory(),
 * getHierarchyPath(), extractCategoryName()) and the language detection they
 * relied on (LanguageDetector, ML Kit language-id) were removed on 2026-11-30:
 * nothing had called them since the initial commit, and the ML Kit library
 * (17.0.4) was not 16 KB page aligned. If OFF title / brand cleaning needs
 * language detection later, ML Kit language-id 17.0.6 supports 16 KB pages
 * (see the roadmap, "Last on the list").
 */
public final class CategoryCleaner {

    private CategoryCleaner() {
        // Static helpers only
    }

    /**
     * Every word with a capital first letter and the rest in lower case:
     * "NESTLE france" -> "Nestle France". Runs of spaces become one space.
     */
    public static String capitalizeWords(String text) {
        if (text == null || text.isEmpty()) return text;

        String[] words = text.split("\\s+");
        StringBuilder result = new StringBuilder();

        for (String word : words) {
            if (!word.isEmpty()) {
                if (result.length() > 0) {
                    result.append(" ");
                }
                result.append(Character.toUpperCase(word.charAt(0)));
                if (word.length() > 1) {
                    result.append(word.substring(1).toLowerCase());
                }
            }
        }

        return result.toString();
    }
}

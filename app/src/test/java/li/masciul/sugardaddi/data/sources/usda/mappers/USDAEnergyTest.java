package li.masciul.sugardaddi.data.sources.usda.mappers;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Energy computed from macros for USDA foods without any energy value.
 */
public class USDAEnergyTest {

    private static final double EPS = 1e-9;

    @Test
    public void allThreeMacros_useAtwaterGeneralFactors() {
        // 10 g protein, 20 g carbohydrate, 5 g fat: 40 + 80 + 45
        assertEquals(165.0, USDAEnergy.kcalFromMacros(10.0, 20.0, 5.0, null), EPS);
    }

    @Test
    public void measuredZeros_count() {
        // A measured 0 is a value: pure fat with protein and carbohydrate at 0
        assertEquals(900.0, USDAEnergy.kcalFromMacros(0.0, 0.0, 100.0, null), EPS);
    }

    @Test
    public void alcohol_isAddedWhenMeasured() {
        assertEquals(165.0 + 70.0, USDAEnergy.kcalFromMacros(10.0, 20.0, 5.0, 10.0), EPS);
    }

    @Test
    public void aMissingMacro_meansNoEnergy() {
        // Olive oil 748608: fat only, protein and carbohydrate not measured
        assertNull(USDAEnergy.kcalFromMacros(null, null, 100.0, null));
        assertNull(USDAEnergy.kcalFromMacros(1.0, null, 80.0, null));
        assertNull(USDAEnergy.kcalFromMacros(1.0, 2.0, null, null));
    }

    @Test
    public void kcalFromKj() {
        assertEquals(100.0, USDAEnergy.kcalFromKj(418.4), EPS);
        assertNull(USDAEnergy.kcalFromKj(null));
    }
}

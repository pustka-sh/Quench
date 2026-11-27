package squeek.appleskin.helpers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** The health a full food bar gives back as it drains, which the HUD shows for food in hand. */
class FoodHelperTest {
    @Test
    void withoutSaturationEachFoodPointAbove17GivesAHeartHalf() {
        // 20, 19 and 18 food each heal 1 before exhaustion takes the bar below 18
        assertEquals(3, FoodHelper.getEstimatedHealthIncrement(20, 0, 0));
    }

    @Test
    void saturationHealsFasterFirst() {
        // 6 saturation: a sixth of a health point for each saturation point spent, then 2 slow heals
        assertEquals(37 / 6f, FoodHelper.getEstimatedHealthIncrement(20, 6, 0), 1e-4f);
    }

    @Test
    void belowEighteenFoodNothingRegenerates() {
        assertEquals(0, FoodHelper.getEstimatedHealthIncrement(17, 20, 0));
    }

    @Test
    void oddValuesEndAtOnce() {
        assertEquals(0, FoodHelper.getEstimatedHealthIncrement(20, Float.NaN, 0));
        assertEquals(0, FoodHelper.getEstimatedHealthIncrement(20, 5, Float.POSITIVE_INFINITY));
        // Saturation too small for exhaustion to change: treated as none, not looped on forever
        float health = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> FoodHelper.getEstimatedHealthIncrement(20, Float.MIN_VALUE, 0));
        assertEquals(3, health);
    }
}

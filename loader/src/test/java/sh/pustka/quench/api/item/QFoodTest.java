package sh.pustka.quench.api.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class QFoodTest {
    @Test
    void foodIsHarmfulIfAnyEffectIs() {
        QFood.Effect regeneration = new QFood.Effect(null, 100, 1, 1.0f, false);
        QFood.Effect hunger = new QFood.Effect(null, 600, 0, 0.8f, true);

        assertFalse(new QFood(4, 9.6f, true, List.of(regeneration)).isHarmful());
        assertTrue(new QFood(4, 0.8f, false, List.of(regeneration, hunger)).isHarmful());
        assertFalse(new QFood(8, 12.8f, false, List.of()).isHarmful());
    }

    @Test
    void itsEffectsCantChangeUnderneathIt() {
        List<QFood.Effect> effects = new ArrayList<>(List.of(new QFood.Effect(null, 600, 0, 0.8f, true)));
        QFood food = new QFood(4, 0.8f, false, effects);

        effects.clear();

        assertEquals(1, food.effects().size());
        assertThrows(UnsupportedOperationException.class, () -> food.effects().clear());
    }
}

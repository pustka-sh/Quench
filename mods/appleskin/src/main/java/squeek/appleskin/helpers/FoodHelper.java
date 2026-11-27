package squeek.appleskin.helpers;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.item.QFood;
import sh.pustka.quench.api.item.QItemStack;
import squeek.appleskin.network.ClientSyncHandler;

/**
 * Food values, from Quench's {@link QFood}, which reads an item's food and consumable components
 * as upstream does. Upstream also lets other mods change the values shown through its
 * {@code FoodValuesEvent}; the port has no API for other mods, so the values are the item's own.
 */
public class FoodHelper
{
	public static boolean isFood(QItemStack itemStack)
	{
		return itemStack.food().isPresent();
	}

	public static boolean canConsume(QPlayer player, QFood food)
	{
		return player.canEat(food);
	}

	/** The item's food values, or null if it isn't food. */
	public static QFood query(QItemStack itemStack)
	{
		return itemStack.food().orElse(null);
	}

	public static boolean isRotten(QFood food)
	{
		return food.isHarmful();
	}

	public static float getEstimatedHealthIncrement(QPlayer player, QFood food)
	{
		// As LivingEntity.isHurt
		if (!(player.health() > 0 && player.health() < player.maxHealth()))
			return 0;

		int foodLevel = Math.min(player.foodLevel() + food.nutrition(), 20);
		float healthIncrement = 0;

		// health for natural regen
		if (foodLevel >= 18.0F && ClientSyncHandler.naturalRegeneration)
		{
			float saturationLevel = Math.min(ClientSyncHandler.saturation(player) + food.saturation(), (float) foodLevel);
			float exhaustionLevel = ClientSyncHandler.exhaustion(player);
			healthIncrement = getEstimatedHealthIncrement(foodLevel, saturationLevel, exhaustionLevel);
		}

		// health for regeneration effect
		for (QFood.Effect effect : food.effects())
		{
			if (effect.effect().equals(Effects.REGENERATION))
			{
				int amplifier = effect.amplifier();
				int duration = effect.ticks();

				// Refer: https://minecraft.fandom.com/wiki/Regeneration
				// Refer: net.minecraft.entity.effect.StatusEffect.canApplyUpdateEffect
				healthIncrement += (float) Math.floor(duration / Math.max(50 >> amplifier, 1));
				break;
			}
		}

		return healthIncrement;
	}

	public static float REGEN_EXHAUSTION_INCREMENT = 6.0F;
	public static float MAX_EXHAUSTION = 4.0F;

	public static float getEstimatedHealthIncrement(int foodLevel, float saturationLevel, float exhaustionLevel)
	{
		float health = 0;

		if (!Float.isFinite(exhaustionLevel) || !Float.isFinite(saturationLevel))
			return 0;

		while (foodLevel >= 18)
		{
			while (exhaustionLevel > MAX_EXHAUSTION)
			{
				exhaustionLevel -= MAX_EXHAUSTION;
				if (saturationLevel > 0)
					saturationLevel = Math.max(saturationLevel - 1, 0);
				else
					foodLevel -= 1;
			}
			// Without this Float.compare, it's possible for this function to get stuck in an infinite loop
			// if saturationLevel is small enough that exhaustionLevel does not actually change representation
			// when it's incremented. This Float.compare makes it so we treat such close-to-zero values as zero.
			if (foodLevel >= 20 && Float.compare(saturationLevel, Float.MIN_NORMAL) > 0)
			{
				// fast regen health
				//
				// Because only health and exhaustionLevel increase in this branch,
				// we know that we will enter this branch again and again on each iteration
				// if exhaustionLevel is not incremented above MAX_EXHAUSTION before the
				// next iteration.
				//
				// So, instead of actually performing those iterations, we can calculate
				// the number of iterations it would take to reach max exhaustion, and
				// add all the health/exhaustion in one go. In practice, this takes the
				// worst-case number of iterations performed in this function from the millions
				// all the way down to around 18.
				//
				// Note: Due to how floating point works, the results of actually doing the
				// iterations and 'simulating' them using multiplication will differ. That is, small increments
				// in a loop can end up with a different (and higher) final result than multiplication
				// due to floating point rounding. In degenerate cases, the difference can be fairly high
				// (when testing, I found a case that had a difference of ~0.3), but this isn't a concern in
				// this particular instance because the 'real' difference as seen by the player
				// would likely take hundreds of thousands of ticks to materialize (since the
				// `limitedSaturationLevel / REGEN_EXHAUSTION_INCREMENT` value must be very
				// small for a difference to occur at all, and therefore numIterationsUntilAboveMax would
				// be very large).
				float limitedSaturationLevel = Math.min(saturationLevel, REGEN_EXHAUSTION_INCREMENT);
				float exhaustionUntilAboveMax = Math.nextUp(MAX_EXHAUSTION) - exhaustionLevel;
				int numIterationsUntilAboveMax = Math.max(1, (int) Math.ceil(exhaustionUntilAboveMax / limitedSaturationLevel));

				health += (limitedSaturationLevel / REGEN_EXHAUSTION_INCREMENT) * numIterationsUntilAboveMax;
				exhaustionLevel += limitedSaturationLevel * numIterationsUntilAboveMax;
			}
			else if (foodLevel >= 18)
			{
				// slow regen health
				health += 1;
				exhaustionLevel += REGEN_EXHAUSTION_INCREMENT;
			}
		}

		return health;
	}

	/**
	 * The effects AppleSkin looks for, in a class of their own so their ids are made only when
	 * first used: tests of the estimate above run without the game's ids.
	 */
	public static final class Effects
	{
		public static final QId POISON = QId.of("minecraft", "poison");
		public static final QId WITHER = QId.of("minecraft", "wither");
		public static final QId REGENERATION = QId.of("minecraft", "regeneration");

		private Effects()
		{
		}
	}
}

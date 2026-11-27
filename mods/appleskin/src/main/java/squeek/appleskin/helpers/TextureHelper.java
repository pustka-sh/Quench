package squeek.appleskin.helpers;

import sh.pustka.quench.api.QId;

public class TextureHelper
{
	public static final QId MOD_ICONS = QId.of("appleskin", "textures/icons.png");
	public static final QId HUNGER_OUTLINE_SPRITE = QId.of("appleskin", "tooltip_hunger_outline");

	// Hunger
	public static final QId FOOD_EMPTY_HUNGER_TEXTURE = QId.of("minecraft", "hud/food_empty_hunger");
	public static final QId FOOD_HALF_HUNGER_TEXTURE = QId.of("minecraft", "hud/food_half_hunger");
	public static final QId FOOD_FULL_HUNGER_TEXTURE = QId.of("minecraft", "hud/food_full_hunger");
	public static final QId FOOD_EMPTY_TEXTURE = QId.of("minecraft", "hud/food_empty");
	public static final QId FOOD_HALF_TEXTURE = QId.of("minecraft", "hud/food_half");
	public static final QId FOOD_FULL_TEXTURE = QId.of("minecraft", "hud/food_full");

	public enum FoodType
	{
		EMPTY,
		HALF,
		FULL,
	}

	public static QId getFoodTexture(boolean isRotten, FoodType type)
	{
		return switch (type)
		{
			case EMPTY -> isRotten ? FOOD_EMPTY_HUNGER_TEXTURE : FOOD_EMPTY_TEXTURE;
			case HALF -> isRotten ? FOOD_HALF_HUNGER_TEXTURE : FOOD_HALF_TEXTURE;
			case FULL -> isRotten ? FOOD_FULL_HUNGER_TEXTURE : FOOD_FULL_TEXTURE;
		};
	}

	// Hearts
	public static final QId HEART_CONTAINER = QId.of("minecraft", "hud/heart/container");
	public static final QId HEART_HARDCORE_CONTAINER = QId.of("minecraft", "hud/heart/container_hardcore");
	public static final QId HEART_FULL = QId.of("minecraft", "hud/heart/full");
	public static final QId HEART_HARDCORE_FULL = QId.of("minecraft", "hud/heart/hardcore_full");
	public static final QId HEART_HALF = QId.of("minecraft", "hud/heart/half");
	public static final QId HEART_HARDCORE_HALF = QId.of("minecraft", "hud/heart/hardcore_half");

	public enum HeartType
	{
		CONTAINER,
		FULL,
		HALF,
	}

	public static QId getHeartTexture(boolean hardcore, HeartType type)
	{
		return switch (type)
		{
			case CONTAINER -> hardcore ? HEART_HARDCORE_CONTAINER : HEART_CONTAINER;
			case FULL -> hardcore ? HEART_HARDCORE_FULL : HEART_FULL;
			case HALF -> hardcore ? HEART_HARDCORE_HALF : HEART_HALF;
		};
	}
}

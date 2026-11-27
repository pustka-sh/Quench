package squeek.appleskin.client;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.client.TooltipImage;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.client.ItemTooltipEvent;
import sh.pustka.quench.api.item.QFood;
import sh.pustka.quench.api.item.QItemStack;
import squeek.appleskin.ModConfig;
import squeek.appleskin.helpers.ColorHelper;
import squeek.appleskin.helpers.FoodHelper;
import squeek.appleskin.helpers.TextureHelper;
import squeek.appleskin.helpers.TextureHelper.FoodType;

/**
 * Food values in items' tooltips: a row of drumsticks for the food an item gives, and a row of
 * smaller icons for its saturation. Upstream adds a text line that its Mixins turn into the image;
 * Quench's {@link ItemTooltipEvent#addImage} does that here.
 */
public class TooltipOverlayHandler
{
	public static TooltipOverlayHandler INSTANCE;

	public static void init()
	{
		INSTANCE = new TooltipOverlayHandler();
	}

	@Listen
	static void onTooltip(ItemTooltipEvent event)
	{
		if (INSTANCE != null)
			INSTANCE.onItemTooltip(event);
	}

	public static class FoodOverlay implements TooltipImage
	{
		/**
		 * Upstream shows an item's own values beside the ones other mods changed them to, through
		 * its API; with no API for other mods here, they're the same.
		 */
		private final QFood defaultFood;
		private final QFood modifiedFood;

		private int biggestHunger;
		private float biggestSaturationIncrement;

		private int hungerBars;
		private String hungerBarsText;

		private int saturationBars;
		private String saturationBarsText;

		FoodOverlay(QFood food)
		{
			this.defaultFood = food;
			this.modifiedFood = food;

			biggestHunger = Math.max(defaultFood.nutrition(), modifiedFood.nutrition());
			biggestSaturationIncrement = Math.max(defaultFood.saturation(), modifiedFood.saturation());

			hungerBars = (int) Math.ceil(Math.abs(biggestHunger) / 2f);
			if (hungerBars > 10)
			{
				hungerBarsText = "x" + ((biggestHunger < 0 ? -1 : 1) * hungerBars);
				hungerBars = 1;
			}

			saturationBars = (int) Math.ceil(Math.abs(biggestSaturationIncrement) / 2f);
			if (saturationBars > 10 || saturationBars == 0)
			{
				saturationBarsText = "x" + ((biggestSaturationIncrement < 0 ? -1 : 1) * saturationBars);
				saturationBars = 1;
			}
		}

		boolean shouldRenderHungerBars()
		{
			return hungerBars > 0;
		}

		public int getHeight()
		{
			// hunger + spacing + saturation + arbitrary spacing,
			// for some reason 3 extra looks best
			return 9 + 1 + 7 + 3;
		}

		public int getWidth(QClient client)
		{
			int hungerBarLength = hungerBars * 9;
			if (hungerBarsText != null)
			{
				hungerBarLength += client.textWidth(hungerBarsText);
			}
			int saturationBarLength = saturationBars * 7;
			if (saturationBarsText != null)
			{
				saturationBarLength += client.textWidth(saturationBarsText);
			}
			return Math.max(hungerBarLength, saturationBarLength);
		}

		@Override
		public void draw(HudCanvas canvas, int x, int y)
		{
			if (TooltipOverlayHandler.INSTANCE != null)
				TooltipOverlayHandler.INSTANCE.onRenderTooltip(canvas, this, x, y);
		}
	}

	public void onItemTooltip(ItemTooltipEvent event)
	{
		// If ModConfig.INSTANCE is null then we're probably still in the init phase
		if (ModConfig.INSTANCE == null)
			return;

		QItemStack hoveredStack = event.stack();
		if (!shouldShowTooltip(hoveredStack))
			return;

		QFood food = FoodHelper.query(hoveredStack);
		if (food == null)
			return;

		FoodOverlay foodOverlay = new FoodOverlay(food);
		if (foodOverlay.shouldRenderHungerBars())
		{
			event.addImage(foodOverlay.getWidth(QClient.get()), foodOverlay.getHeight(), foodOverlay);
		}
	}

	enum FoodOutline
	{
		NEGATIVE,
		EXTRA,
		NORMAL,
		PARTIAL,
		MISSING;

		public int argb()
		{
			return switch (this)
			{
				case NEGATIVE -> ColorHelper.argbFromRGBA(1.0f, 1.0f, 1.0f, 1.0f);
				case EXTRA -> ColorHelper.argbFromRGBA(0.06f, 0.32f, 0.02f, 1.0f);
				case NORMAL -> ColorHelper.argbFromRGBA(0.0f, 0.0f, 0.0f, 1.0f);
				case PARTIAL -> ColorHelper.argbFromRGBA(0.53f, 0.21f, 0.08f, 1.0f);
				case MISSING -> ColorHelper.argbFromRGBA(0.62f, 0.0f, 0.0f, 0.5f);
			};
		}

		public static FoodOutline get(int modifiedFoodHunger, int defaultFoodHunger, int i)
		{
			if (modifiedFoodHunger < 0)
				return NEGATIVE;
			else if (modifiedFoodHunger > defaultFoodHunger && defaultFoodHunger <= i)
				return EXTRA;
			else if (modifiedFoodHunger > i + 1 || defaultFoodHunger == modifiedFoodHunger)
				return NORMAL;
			else if (modifiedFoodHunger == i + 1)
				return PARTIAL;
			else
				return MISSING;
		}
	}

	public void onRenderTooltip(HudCanvas context, FoodOverlay foodOverlay, int toolTipX, int toolTipY)
	{
		// If ModConfig.INSTANCE is null then we're probably still in the init phase
		if (context == null || ModConfig.INSTANCE == null)
			return;

		// Not found overlay text lines, maybe some mods removed it.
		if (foodOverlay == null)
			return;

		QFood defaultFood = foodOverlay.defaultFood;
		QFood modifiedFood = foodOverlay.modifiedFood;

		int x = toolTipX;
		int y = toolTipY;

		int defaultFoodHunger = defaultFood.nutrition();
		int modifiedFoodHunger = modifiedFood.nutrition();

		// Render from right to left so that the icons 'face' the right way
		x += (foodOverlay.hungerBars - 1) * 9;

		boolean isRotten = FoodHelper.isRotten(modifiedFood);

		for (int i = 0; i < foodOverlay.hungerBars * 2; i += 2)
		{
			context.sprite(TextureHelper.FOOD_EMPTY_TEXTURE, x, y, 9, 9);

			FoodOutline outline = FoodOutline.get(modifiedFoodHunger, defaultFoodHunger, i);
			if (outline != FoodOutline.NORMAL)
			{
				context.sprite(TextureHelper.HUNGER_OUTLINE_SPRITE, x, y, 9, 9, outline.argb());
			}

			boolean isDefaultHalf = defaultFoodHunger - 1 == i;
			QId defaultFoodIcon = TextureHelper.getFoodTexture(isRotten, isDefaultHalf ? FoodType.HALF : FoodType.FULL);
			context.sprite(defaultFoodIcon, x, y, 9, 9, ColorHelper.argbFromRGBA(1.0F, 1.0F, 1.0F, 0.25F));

			if (modifiedFoodHunger > i)
			{
				boolean isModifiedHalf = modifiedFoodHunger - 1 == i;
				QId modifiedFoodIcon = TextureHelper.getFoodTexture(isRotten, isModifiedHalf ? FoodType.HALF : FoodType.FULL);
				context.sprite(modifiedFoodIcon, x, y, 9, 9);
			}

			x -= 9;
		}
		if (foodOverlay.hungerBarsText != null)
		{
			x += 18;
			String text = foodOverlay.hungerBarsText;
			context.scaled(0.75f, x, y, small -> small.text(text, 2, 2, 0xFFAAAAAA));
		}

		x = toolTipX;
		y += 10;

		float modifiedSaturationIncrement = modifiedFood.saturation();
		float absModifiedSaturationIncrement = Math.abs(modifiedSaturationIncrement);

		// Render from right to left so that the icons 'face' the right way
		x += (foodOverlay.saturationBars - 1) * 7;

		for (int i = 0; i < foodOverlay.saturationBars * 2; i += 2)
		{
			float effectiveSaturationOfBar = (absModifiedSaturationIncrement - i) / 2f;

			boolean shouldBeFaded = absModifiedSaturationIncrement <= i;
			int color = shouldBeFaded ? ColorHelper.argbFromRGBA(1.0F, 1.0F, 1.0F, 0.5F) : ColorHelper.argbFromRGBA(1.0F, 1.0F, 1.0F, 1.0F);
			context.texture(TextureHelper.MOD_ICONS, x, y, effectiveSaturationOfBar >= 1 ? 21 : effectiveSaturationOfBar > 0.5 ? 14 : effectiveSaturationOfBar > 0.25 ? 7 : effectiveSaturationOfBar > 0 ? 0 : 28, modifiedSaturationIncrement >= 0 ? 27 : 34, 7, 7, 256, 256, color);

			x -= 7;
		}
		if (foodOverlay.saturationBarsText != null)
		{
			x += 14;
			String text = foodOverlay.saturationBarsText;
			context.scaled(0.75f, x, y, small -> small.text(text, 2, 1, 0xFFAAAAAA));
		}
	}

	private boolean shouldShowTooltip(QItemStack hoveredStack)
	{
		if (hoveredStack.isEmpty())
		{
			return false;
		}

		// Upstream leaves out items that hide their tooltips, as ItemStack.getTooltip does;
		// Quench doesn't fire the tooltip event for them

		boolean shouldShowTooltip = (ModConfig.INSTANCE.showFoodValuesInTooltip && QClient.get().isShiftDown()) || ModConfig.INSTANCE.showFoodValuesInTooltipAlways;
		if (!shouldShowTooltip)
		{
			return false;
		}

		if (!FoodHelper.isFood(hoveredStack))
		{
			return false;
		}

		return true;
	}
}

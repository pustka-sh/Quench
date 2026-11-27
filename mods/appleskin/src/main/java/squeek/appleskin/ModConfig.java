package squeek.appleskin;

import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import sh.pustka.quench.api.Quench;

/**
 * AppleSkin's settings, in {@code config/appleskin.json5} as on Fabric, so a game folder that comes
 * over keeps them. Upstream reads and writes the file with Jankson, which a Quench mod doesn't
 * have, so the port reads the flat object itself and writes it back in the same shape, each
 * setting with its comment.
 */
public class ModConfig
{
	public static ModConfig INSTANCE;
	public static Path PATH;

	private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
	private static final Pattern SETTING = Pattern.compile("\"?([A-Za-z]\\w*)\"?\\s*:\\s*([^,\\s}]+)");

	public static void init()
	{
		PATH = Quench.configDir().resolve("appleskin.json5");
		INSTANCE = new ModConfig();
		try
		{
			if (Files.exists(PATH))
				INSTANCE = read(Files.readString(PATH));
			else
				INSTANCE.save();
		}
		catch (IOException e)
		{
			AppleSkin.LOGGER.error("Couldn't read or write AppleSkin's settings in {}, so it uses its defaults", PATH, e);
		}
	}

	public void save() throws IOException
	{
		Files.createDirectories(PATH.getParent());
		Files.writeString(PATH, write());
	}

	/** The settings in a file's text. Any it leaves out, or gives a value that doesn't fit, keep their defaults. */
	static ModConfig read(String text)
	{
		ModConfig config = new ModConfig();
		Matcher setting = SETTING.matcher(COMMENTS.matcher(text).replaceAll(""));
		while (setting.find())
		{
			if (!config.set(setting.group(1), setting.group(2)))
				AppleSkin.LOGGER.warn("AppleSkin has no setting {} that takes {}, so it's left out", setting.group(1), setting.group(2));
		}
		return config;
	}

	/** The file's text: an object of the settings, each with its comment above it. */
	String write()
	{
		StringBuilder out = new StringBuilder("{\n");
		List<Field> settings = settings();
		for (int i = 0; i < settings.size(); i++)
		{
			Field field = settings.get(i);
			out.append("\t// ").append(field.getAnnotation(Comment.class).value()).append('\n');
			out.append("\t\"").append(field.getName()).append("\": ").append(value(field)).append(i < settings.size() - 1 ? ",\n" : "\n");
		}
		return out.append("}\n").toString();
	}

	private boolean set(String name, String value)
	{
		for (Field field : settings())
		{
			if (!field.getName().equals(name))
				continue;
			try
			{
				if (field.getType() == boolean.class && (value.equals("true") || value.equals("false")))
				{
					field.setBoolean(this, Boolean.parseBoolean(value));
					return true;
				}
				if (field.getType() == float.class)
				{
					float number = Float.parseFloat(value);
					if (Float.isFinite(number))
					{
						field.setFloat(this, number);
						return true;
					}
				}
			}
			catch (NumberFormatException ignored)
			{
				// Not a number: the default stays
			}
			catch (IllegalAccessException e)
			{
				throw new IllegalStateException(e);
			}
			return false;
		}
		return false;
	}

	private Object value(Field field)
	{
		try
		{
			return field.get(this);
		}
		catch (IllegalAccessException e)
		{
			throw new IllegalStateException(e);
		}
	}

	/** The settings, as Jankson finds them: the public fields, in the order they're declared. */
	private static List<Field> settings()
	{
		List<Field> settings = new ArrayList<>();
		for (Field field : ModConfig.class.getDeclaredFields())
		{
			if (Modifier.isPublic(field.getModifiers()) && !Modifier.isStatic(field.getModifiers()))
				settings.add(field);
		}
		return settings;
	}

	/** A setting's comment, which the file shows above it, as Jankson's {@code @Comment} does upstream. */
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.FIELD)
	@interface Comment
	{
		String value();
	}

	@Comment("If true, shows the hunger and saturation values of food in its tooltip while holding SHIFT")
	public boolean showFoodValuesInTooltip = true;

	@Comment("If true, shows the hunger and saturation values of food in its tooltip automatically (without needing to hold SHIFT)")
	public boolean showFoodValuesInTooltipAlways = true;

	@Comment("If true, shows your current saturation level overlayed on the hunger bar")
	public boolean showSaturationHudOverlay = true;

	@Comment("If true, shows the hunger (and saturation if showSaturationHudOverlay is true) that would be restored by food you are currently holding")
	public boolean showFoodValuesHudOverlay = true;

	@Comment("If true, enables the hunger/saturation/health overlays for food in your off-hand")
	public boolean showFoodValuesHudOverlayWhenOffhand = true;

	@Comment("If true, shows your food exhaustion as a progress bar behind the hunger bar")
	public boolean showFoodExhaustionHudUnderlay = true;

	@Comment("If true, shows estimated health restored by food on the health bar")
	public boolean showFoodHealthHudOverlay = true;

	@Comment("If true, health/hunger overlay will shake to match Minecraft's icon animations")
	public boolean showVanillaAnimationsOverlay = true;

	@Comment("Alpha value of the flashing icons at their most visible point (1.0 = fully opaque, 0.0 = fully transparent)")
	public float maxHudOverlayFlashAlpha = 0.65f;
}

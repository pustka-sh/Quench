package squeek.appleskin.helpers;

public class ColorHelper
{
	public static int argbFromRGBA(float r, float g, float b, float a)
	{
		return ((int) Math.floor(a * 255.0) << 24) |
			((int) Math.floor(r * 255.0) << 16) |
			((int) Math.floor(g * 255.0) << 8) |
			(int) Math.floor(b * 255.0);
	}
}

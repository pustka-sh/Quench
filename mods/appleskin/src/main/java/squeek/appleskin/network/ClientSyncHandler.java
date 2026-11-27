package squeek.appleskin.network;

import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.client.ClientTickEvent;

/**
 * The client's side: what the server last sent. Upstream writes saturation and exhaustion into the
 * client player's own food data. Quench's API reads those but doesn't set them, so the port keeps
 * them here, and the player's own values stand in until the server sends any; a server without
 * AppleSkin never does.
 */
public class ClientSyncHandler
{
	public static boolean naturalRegeneration = true;
	private static float saturation = Float.NaN;
	private static float exhaustion = Float.NaN;

	public static void init()
	{
		SyncHandler.EXHAUSTION.onClient(value -> exhaustion = value);
		SyncHandler.SATURATION.onClient(value -> saturation = value);
		SyncHandler.NATURAL_REGENERATION.onClient(value -> naturalRegeneration = value);
	}

	/** The player's saturation as the server has it: Minecraft only sends it now and then. */
	public static float saturation(QPlayer player)
	{
		return Float.isNaN(saturation) ? player.saturation() : saturation;
	}

	/** The player's exhaustion as the server has it: Minecraft never sends it. */
	public static float exhaustion(QPlayer player)
	{
		return Float.isNaN(exhaustion) ? player.exhaustion() : exhaustion;
	}

	/**
	 * Not upstream's: outside a world, what the last server sent is forgotten, so the next server
	 * starts from Minecraft's own values, even one without AppleSkin.
	 */
	@Listen
	static void onClientTick(ClientTickEvent.Start event)
	{
		if (event.client().world().isEmpty())
		{
			naturalRegeneration = true;
			saturation = Float.NaN;
			exhaustion = Float.NaN;
		}
	}
}

package squeek.appleskin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.ClientModInitializer;
import squeek.appleskin.client.HUDOverlayHandler;
import squeek.appleskin.client.TooltipOverlayHandler;
import squeek.appleskin.network.ClientSyncHandler;

/**
 * AppleSkin's client entrypoint. Upstream also runs other mods' {@code appleskin} entrypoints,
 * which register for its own events, and adds its lines to the F3 screen; the port has neither.
 */
public class AppleSkin implements ClientModInitializer
{
	public static final Logger LOGGER = LoggerFactory.getLogger("AppleSkin");

	@Override
	public void onInitializeClient()
	{
		ClientSyncHandler.init();
		ModConfig.init();
		HUDOverlayHandler.init();
		TooltipOverlayHandler.init();
	}
}

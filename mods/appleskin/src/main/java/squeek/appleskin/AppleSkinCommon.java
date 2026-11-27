package squeek.appleskin;

import sh.pustka.quench.api.ModInitializer;
import squeek.appleskin.network.SyncHandler;

public class AppleSkinCommon implements ModInitializer
{
	@Override
	public void onInitialize()
	{
		SyncHandler.init();
	}
}

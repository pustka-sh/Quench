package squeek.appleskin.network;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.player.PlayerJoinEvent;
import sh.pustka.quench.api.event.player.PlayerLeaveEvent;
import sh.pustka.quench.api.event.server.ServerStoppedEvent;
import sh.pustka.quench.api.event.server.ServerTickEvent;
import sh.pustka.quench.api.net.MessageInput;
import sh.pustka.quench.api.net.MessageType;
import sh.pustka.quench.api.server.QServer;

/**
 * The server's side: it sends each player their saturation and exhaustion as they change, and
 * whether health regenerates naturally, which the client needs to estimate the health food gives.
 * Upstream's payload classes are Quench message types here, and its Mixins into
 * {@code ServerPlayer} and {@code PlayerList} are Quench's tick and join events.
 */
public class SyncHandler
{
	public static final MessageType<Float> EXHAUSTION = MessageType.of(QId.of("appleskin", "exhaustion"),
		(exhaustion, out) -> out.writeFloat(exhaustion), MessageInput::readFloat);
	public static final MessageType<Float> SATURATION = MessageType.of(QId.of("appleskin", "saturation"),
		(saturation, out) -> out.writeFloat(saturation), MessageInput::readFloat);
	public static final MessageType<Boolean> NATURAL_REGENERATION = MessageType.of(QId.of("appleskin", "natural_regeneration"),
		(naturalRegeneration, out) -> out.writeBoolean(naturalRegeneration), MessageInput::readBoolean);

	private static final QId NATURAL_HEALTH_REGENERATION = QId.of("minecraft", "natural_health_regeneration");

	/**
	 * Declares the messages above, which loading this class does: from the main entrypoint, so
	 * both sides know them before one arrives.
	 */
	public static void init()
	{
	}

	/*
	 * Sync saturation (vanilla MC only syncs when it hits 0)
	 * Sync exhaustion (vanilla MC does not sync it at all)
	 */
	private static final Map<UUID, Float> lastSaturationLevels = new HashMap<UUID, Float>();
	private static final Map<UUID, Float> lastExhaustionLevels = new HashMap<UUID, Float>();
	private static boolean naturalRegeneration = true;

	public static void onPlayerUpdate(QPlayer player)
	{
		Float lastSaturationLevel = lastSaturationLevels.get(player.uuid());
		Float lastExhaustionLevel = lastExhaustionLevels.get(player.uuid());

		float saturation = player.saturation();
		if (lastSaturationLevel == null || lastSaturationLevel != saturation)
		{
			SATURATION.send(player, saturation);
			lastSaturationLevels.put(player.uuid(), saturation);
		}

		float exhaustionLevel = player.exhaustion();
		if (lastExhaustionLevel == null || Math.abs(lastExhaustionLevel - exhaustionLevel) >= 0.01f)
		{
			EXHAUSTION.send(player, exhaustionLevel);
			lastExhaustionLevels.put(player.uuid(), exhaustionLevel);
		}
	}

	@Listen
	static void onPlayerJoin(PlayerJoinEvent event)
	{
		onPlayerLoggedIn(event.player());
	}

	public static void onPlayerLoggedIn(QPlayer player)
	{
		lastSaturationLevels.remove(player.uuid());
		lastExhaustionLevels.remove(player.uuid());
		// Assumed to be true by default, so we only need to update the client if it's actually false
		if (!naturalRegeneration) {
			NATURAL_REGENERATION.send(player, false);
		}
	}

	/** Not upstream's: a player who leaves is forgotten, rather than kept until they join again. */
	@Listen
	static void onPlayerLeave(PlayerLeaveEvent event)
	{
		lastSaturationLevels.remove(event.player().uuid());
		lastExhaustionLevels.remove(event.player().uuid());
	}

	/**
	 * Upstream syncs as each player ticks and reads the game rule as each world ticks; here the
	 * end of each server tick does both.
	 */
	@Listen
	static void onServerTick(ServerTickEvent.End event)
	{
		QServer server = event.server();
		boolean cur = server.booleanRule(NATURAL_HEALTH_REGENERATION);
		if (naturalRegeneration != cur) {
			for (QPlayer player : server.players()) {
				NATURAL_REGENERATION.send(player, cur);
			}
			naturalRegeneration = cur;
		}
		for (QPlayer player : server.players()) {
			onPlayerUpdate(player);
		}
	}

	/** Not upstream's: a singleplayer world that closes takes what was sent with it, so the next one starts afresh. */
	@Listen
	static void onServerStopped(ServerStoppedEvent event)
	{
		lastSaturationLevels.clear();
		lastExhaustionLevels.clear();
		naturalRegeneration = true;
	}
}

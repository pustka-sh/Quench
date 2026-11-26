package sh.pustka.quench.api.event.entity;

import java.util.Optional;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QEntity;
import sh.pustka.quench.api.entity.QLivingEntity;
import sh.pustka.quench.api.event.Event;

/** A mob, animal or player dies, on the server, before it drops its loot. Fires once per death. */
public interface EntityDeathEvent extends Event {
    QLivingEntity entity();

    /** What killed it, such as {@code minecraft:player_attack}, {@code minecraft:fall} or {@code minecraft:lava}. */
    QId damageType();

    /** The entity responsible, if any: the player or mob that attacked, or the one that shot the arrow. */
    Optional<QEntity> attacker();
}

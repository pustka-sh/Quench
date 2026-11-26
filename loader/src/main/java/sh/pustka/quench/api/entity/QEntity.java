package sh.pustka.quench.api.entity;

import java.util.UUID;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QWorld;
import sh.pustka.quench.impl.adapter.EntityAdapter;

/** Anything in the world that moves on its own or can be moved: mobs, players, items on the ground, arrows. */
public interface QEntity {
    /** The id that tells it apart from every other entity, kept when it's saved. */
    default UUID uuid() {
        return EntityAdapter.uuid(this);
    }

    /** What kind it is, such as {@code minecraft:zombie}. */
    default QId type() {
        return EntityAdapter.type(this);
    }

    /** The dimension it's in. */
    default QWorld world() {
        return EntityAdapter.world(this);
    }

    default double x() {
        return EntityAdapter.x(this);
    }

    /** Height of its feet. */
    default double y() {
        return EntityAdapter.y(this);
    }

    default double z() {
        return EntityAdapter.z(this);
    }

    /** The block its feet are in. */
    default QPos blockPos() {
        return EntityAdapter.blockPos(this);
    }

    /** False once it's died or been removed. */
    default boolean isAlive() {
        return EntityAdapter.isAlive(this);
    }

    /** Takes it out of the world, without dying or dropping anything. Players can't be removed. */
    default void remove() {
        EntityAdapter.remove(this);
    }
}

package sh.pustka.quench.impl.adapter;

import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QEntity;
import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QLivingEntity;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QWorld;

/** Entities are Minecraft's {@code Entity}s, and living ones its {@code LivingEntity}s. */
public final class EntityAdapter {
    private EntityAdapter() {
    }

    static Entity vanilla(QEntity entity) {
        return (Entity) (Object) entity;
    }

    static LivingEntity vanilla(QLivingEntity entity) {
        return (LivingEntity) (Object) entity;
    }

    static QEntity api(Entity entity) {
        return (QEntity) (Object) entity;
    }

    public static UUID uuid(QEntity entity) {
        return vanilla(entity).getUUID();
    }

    public static QId type(QEntity entity) {
        return IdAdapter.api(vanilla(entity).getType().builtInRegistryHolder().key().identifier());
    }

    public static QWorld world(QEntity entity) {
        return (QWorld) (Object) vanilla(entity).level();
    }

    public static double x(QEntity entity) {
        return vanilla(entity).getX();
    }

    public static double y(QEntity entity) {
        return vanilla(entity).getY();
    }

    public static double z(QEntity entity) {
        return vanilla(entity).getZ();
    }

    public static QPos blockPos(QEntity entity) {
        return PosAdapter.api(vanilla(entity).blockPosition());
    }

    public static boolean isAlive(QEntity entity) {
        return vanilla(entity).isAlive();
    }

    public static void remove(QEntity entity) {
        Entity vanilla = vanilla(entity);
        if (vanilla instanceof Player) {
            throw new IllegalArgumentException("Players can't be removed from the world; " + vanilla.getName().getString() + " has to leave");
        }
        vanilla.discard();
    }

    public static float health(QLivingEntity entity) {
        return vanilla(entity).getHealth();
    }

    public static float maxHealth(QLivingEntity entity) {
        return vanilla(entity).getMaxHealth();
    }

    public static float absorption(QLivingEntity entity) {
        return vanilla(entity).getAbsorptionAmount();
    }

    public static QItemStack mainHandItem(QLivingEntity entity) {
        return ItemStackAdapter.api(vanilla(entity).getMainHandItem());
    }

    public static QItemStack offHandItem(QLivingEntity entity) {
        return ItemStackAdapter.api(vanilla(entity).getOffhandItem());
    }

    public static void setItemInHand(QLivingEntity entity, QHand hand, QItemStack stack) {
        vanilla(entity).setItemInHand(hand == QHand.MAIN_HAND ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, ItemStackAdapter.vanilla(stack));
    }

    public static boolean hasEffect(QLivingEntity entity, QId effect) {
        Optional<Holder.Reference<MobEffect>> holder = BuiltInRegistries.MOB_EFFECT.get(IdAdapter.vanilla(effect));
        return holder.isPresent() && vanilla(entity).hasEffect(holder.get());
    }
}

package sh.pustka.quench.impl.anneal;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * Stands in for an entity whose mod isn't installed, where that entity was, and keeps its saved
 * data exactly; {@link EntityPlaceholders} turns it back when the entity's type exists again. It
 * does nothing: it doesn't move, can't be hurt, pushed or blown up, and sets off nothing. Its
 * type's tracking range is 0, like vanilla's marker, so it never reaches a client, which would
 * have no renderer for it. Anything riding it stays riding it.
 */
public final class PlaceholderEntity extends Entity {
    private CompoundTag originalEntity;

    public PlaceholderEntity(EntityType<? extends PlaceholderEntity> type, Level level) {
        super(type, level);
        setNoGravity(true);
    }

    /** The replaced entity's saved data, without its riders, who ride the placeholder instead. */
    public CompoundTag originalEntity() {
        return originalEntity;
    }

    @Override
    public void tick() {
        // Nothing moves, burns, drowns or travels through portals
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        return false;
    }

    @Override
    public boolean ignoreExplosion(Explosion explosion) {
        return true;
    }

    @Override
    public PushReaction getPistonPushReaction() {
        return PushReaction.IGNORE_ENTITY;
    }

    @Override
    public boolean isIgnoringBlockTriggers() {
        return true;
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        originalEntity = input.read(EntityPlaceholders.ORIGINAL_ENTITY, CompoundTag.CODEC).orElse(null);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        if (originalEntity != null) {
            output.store(EntityPlaceholders.ORIGINAL_ENTITY, CompoundTag.CODEC, originalEntity);
        }
    }
}

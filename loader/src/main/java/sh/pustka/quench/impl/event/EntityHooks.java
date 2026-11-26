package sh.pustka.quench.impl.event;

import java.util.Optional;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QEntity;
import sh.pustka.quench.api.entity.QLivingEntity;
import sh.pustka.quench.api.event.entity.EntityDeathEvent;

/** Entities' events, fired by Quench's patches on the server thread. */
public final class EntityHooks {
    static volatile Dispatcher<Death> death;

    private EntityHooks() {
    }

    /**
     * In {@code LivingEntity.die}, just inside its check that the entity isn't already dead or
     * removed, so each death fires once; before it drops its loot.
     */
    public static void dying(LivingEntity entity, DamageSource source) {
        Dispatcher<Death> dispatcher = death;
        if (dispatcher != null && entity.level() instanceof ServerLevel) {
            Death event = dispatcher.acquire();
            event.entity = (QLivingEntity) (Object) entity;
            event.source = source;
            dispatcher.fire(event);
        }
    }

    static final class Death extends EventImpl implements EntityDeathEvent {
        QLivingEntity entity;
        DamageSource source;

        @Override
        public QLivingEntity entity() {
            return entity;
        }

        @Override
        public QId damageType() {
            return source.typeHolder().unwrapKey()
                    .map(key -> (QId) (Object) key.identifier())
                    .orElseGet(() -> QId.of("minecraft", "generic"));
        }

        @Override
        public Optional<QEntity> attacker() {
            return Optional.ofNullable((QEntity) (Object) source.getEntity());
        }

        @Override
        protected void clear() {
            entity = null;
            source = null;
        }
    }
}

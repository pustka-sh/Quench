package sh.pustka.quench.launch.mixin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.spongepowered.asm.logging.Level;
import org.spongepowered.asm.logging.LoggerAdapterAbstract;

/** Sends Mixin's log messages to the game's own log, through SLF4J. Mixin also uses "{}" placeholders. */
final class MixinLogger extends LoggerAdapterAbstract {
    private final Logger logger;

    MixinLogger(String name) {
        super(name);
        this.logger = LoggerFactory.getLogger(name);
    }

    @Override
    public String getType() {
        return "SLF4J";
    }

    @Override
    public void catching(Level level, Throwable t) {
        log(level, "Catching " + t, t);
    }

    @Override
    public void log(Level level, String message, Object... params) {
        at(level).log(message, params);
    }

    @Override
    public void log(Level level, String message, Throwable t) {
        at(level).setCause(t).log(message);
    }

    @Override
    public <T extends Throwable> T throwing(T t) {
        log(Level.WARN, "Throwing " + t, t);
        return t;
    }

    private LoggingEventBuilder at(Level level) {
        return logger.atLevel(switch (level) {
            case FATAL, ERROR -> org.slf4j.event.Level.ERROR;
            case WARN -> org.slf4j.event.Level.WARN;
            case INFO -> org.slf4j.event.Level.INFO;
            case DEBUG -> org.slf4j.event.Level.DEBUG;
            case TRACE -> org.slf4j.event.Level.TRACE;
        });
    }
}

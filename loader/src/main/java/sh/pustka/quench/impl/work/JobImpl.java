package sh.pustka.quench.impl.work;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.work.Job;
import sh.pustka.quench.impl.Mods;

/**
 * One job: runs on a worker, then hands its result or failure to callbacks on the thread that
 * submitted it. A finished job is delivered there once, to every callback registered by then; one
 * registered later is called on its own. Only then is an unhandled failure logged, so an
 * {@code onFailure} chained right after submitting is never too late.
 */
final class JobImpl<T> implements Job<T> {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    private final String mod;
    /** The thread to hand back to, or null for a job submitted elsewhere, whose failures go to callbacks right away. */
    private final Executor main;
    private final List<Consumer<? super T>> thens = new ArrayList<>();
    private final List<Consumer<? super Throwable>> failures = new ArrayList<>();
    private Future<?> future;
    private boolean done;
    private boolean delivered;
    private volatile boolean cancelled;
    private T result;
    private Throwable failure;

    JobImpl(String mod, Executor main) {
        this.mod = mod;
        this.main = main;
    }

    void start(ExecutorService pool, Callable<T> task) {
        Future<?> submitted = pool.submit(() -> run(task));
        synchronized (this) {
            future = submitted;
        }
    }

    private void run(Callable<T> task) {
        if (cancelled) {
            return;
        }
        long start = System.nanoTime();
        try {
            finish(task.call(), null);
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            finish(null, e);
        } finally {
            WorkerPool.count(mod, System.nanoTime() - start);
        }
    }

    private void finish(T value, Throwable thrown) {
        synchronized (this) {
            done = true;
            result = value;
            failure = thrown;
        }
        if (main != null) {
            main.execute(this::deliver);
        } else {
            deliver();
        }
    }

    /** On the thread handed back to: every callback registered by now, once. */
    private void deliver() {
        List<Consumer<? super T>> toCall;
        List<Consumer<? super Throwable>> toFail;
        synchronized (this) {
            delivered = true;
            toCall = List.copyOf(thens);
            toFail = List.copyOf(failures);
        }
        if (cancelled) {
            return;
        }
        if (failure == null) {
            toCall.forEach(callback -> callback.accept(result));
        } else if (!toFail.isEmpty()) {
            toFail.forEach(callback -> callback.accept(failure));
        } else {
            Mods.LoadedMod owner = mod == null ? null : Mods.info(mod);
            LOGGER.warn("{}'s job on a worker thread failed; the game carries on", owner == null ? "A mod" : owner.name() + " (" + mod + ")", failure);
        }
    }

    /** A callback registered once the job was delivered: called on its own, on the thread handed back to. */
    private void late(Runnable call) {
        Runnable guarded = () -> {
            if (!cancelled) {
                call.run();
            }
        };
        if (main != null) {
            main.execute(guarded);
        } else {
            guarded.run();
        }
    }

    @Override
    public Job<T> thenOnMain(Consumer<? super T> callback) {
        if (main == null) {
            throw new IllegalStateException("Only a job submitted from the server thread or the client's can hand its result back to it");
        }
        boolean now;
        synchronized (this) {
            now = delivered;
            if (!delivered) {
                thens.add(callback);
            }
        }
        if (now && failure == null) {
            late(() -> callback.accept(result));
        }
        return this;
    }

    @Override
    public Job<T> onFailure(Consumer<? super Throwable> callback) {
        boolean now;
        synchronized (this) {
            now = delivered;
            if (!delivered) {
                failures.add(callback);
            }
        }
        if (now && failure != null) {
            late(() -> callback.accept(failure));
        }
        return this;
    }

    @Override
    public synchronized boolean isDone() {
        return done || cancelled;
    }

    @Override
    public void cancel() {
        cancelled = true;
        Future<?> running;
        synchronized (this) {
            running = future;
        }
        if (running != null) {
            running.cancel(false);
        }
    }
}

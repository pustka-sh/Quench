package sh.pustka.quench.impl;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

import net.minecraft.ReportedException;
import net.minecraft.util.ThreadingDetector;

/**
 * Vanilla's {@link ThreadingDetector}, which every chunk palette carries, with its two lock
 * objects replaced by one int field. Vanilla gives each detector a Semaphore and a ReentrantLock,
 * and a world has a palette for every 16-block section of every loaded chunk, on both the client
 * and the integrated server: about 137,000 detectors at a view distance of 12. Quench's patch
 * leaves the two lock fields null and adds the field {@code quenchState}, which these methods
 * use: free, held, or held with another thread waiting.
 *
 * <p>The checks are vanilla's. One thread at a time may change a palette. A second thread that
 * tries while the first is at it is recorded and waits for the first to finish; then both fail
 * with the report vanilla makes from the two threads' stacks. Taking and releasing a free palette
 * is one compare-and-set each, where vanilla's locks take four between them.
 */
public final class LightThreadingDetector {
    private static final int FREE = 0;
    private static final int HELD = 1;
    private static final int CONTENDED = 2;

    private static final VarHandle STATE;
    private static final VarHandle NAME;
    private static final VarHandle FAILED_THREAD;
    private static final VarHandle FULL_EXCEPTION;

    static {
        try {
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(ThreadingDetector.class, MethodHandles.lookup());
            STATE = lookup.findVarHandle(ThreadingDetector.class, "quenchState", int.class);
            NAME = lookup.findVarHandle(ThreadingDetector.class, "name", String.class);
            FAILED_THREAD = lookup.findVarHandle(ThreadingDetector.class, "threadThatFailedToAcquire", Thread.class);
            FULL_EXCEPTION = lookup.findVarHandle(ThreadingDetector.class, "fullException", ReportedException.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private LightThreadingDetector() {
    }

    /** Replaces {@code ThreadingDetector.checkAndLock}. */
    public static void checkAndLock(ThreadingDetector detector) {
        if (!STATE.compareAndSet(detector, FREE, HELD)) {
            waitForHolder(detector);
        }
    }

    /** Replaces {@code ThreadingDetector.checkAndUnlock}. */
    public static void checkAndUnlock(ThreadingDetector detector) {
        if (!STATE.compareAndSet(detector, HELD, FREE)) {
            releaseContended(detector);
        }
    }

    /**
     * Another thread holds the palette: marks it contended, records this thread, and waits for
     * the holder's release, which makes the report this thread then throws too, as vanilla's
     * blocking acquire does. If the holder released before this thread got here, it takes the
     * palette after all, as vanilla's second try would.
     */
    private static void waitForHolder(ThreadingDetector detector) {
        ReportedException failure;
        synchronized (detector) {
            while (true) {
                int state = (int) STATE.getVolatile(detector);
                if (state == FREE) {
                    if (STATE.compareAndSet(detector, FREE, HELD)) {
                        return;
                    }
                } else if (state == CONTENDED || STATE.compareAndSet(detector, HELD, CONTENDED)) {
                    break;
                }
            }
            // The holder's release can't read this until wait() below lets go of the monitor
            FAILED_THREAD.setVolatile(detector, Thread.currentThread());
            boolean interrupted = false;
            while ((int) STATE.getVolatile(detector) != FREE) {
                try {
                    detector.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    interrupted = true;
                    break;
                }
            }
            if (!interrupted) {
                // Vanilla's waiter ends up with the semaphore and never gives it back
                STATE.setVolatile(detector, HELD);
            }
            failure = (ReportedException) FULL_EXCEPTION.getVolatile(detector);
        }
        throw failure;
    }

    /**
     * Releases a palette another thread waits for, failing with the report of both threads'
     * stacks, as vanilla's release does once it sees a thread that failed to acquire.
     */
    private static void releaseContended(ThreadingDetector detector) {
        synchronized (detector) {
            if ((int) STATE.getVolatile(detector) != CONTENDED) {
                // Released without being held, which vanilla's semaphore also lets pass
                return;
            }
            // Set by the waiting thread before it let go of the monitor
            Thread failed = (Thread) FAILED_THREAD.getVolatile(detector);
            ReportedException report = ThreadingDetector.makeThreadingException((String) NAME.get(detector), failed);
            FULL_EXCEPTION.setVolatile(detector, report);
            STATE.setVolatile(detector, FREE);
            detector.notifyAll();
            throw report;
        }
    }
}

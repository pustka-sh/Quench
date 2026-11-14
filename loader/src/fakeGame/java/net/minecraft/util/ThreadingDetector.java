package net.minecraft.util;

import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import net.minecraft.ReportedException;

/**
 * Vanilla's detector as Minecraft 26.3 has it, which every chunk palette keeps, except that its
 * report names the two threads instead of making a crash report with their stacks.
 */
public class ThreadingDetector {
    private final String name;
    private final Semaphore lock = new Semaphore(1);
    private final Lock stackTraceLock = new ReentrantLock();
    private volatile Thread threadThatFailedToAcquire;
    private volatile ReportedException fullException;

    public ThreadingDetector(String name) {
        this.name = name;
    }

    public void checkAndLock() {
        boolean released = false;
        try {
            this.stackTraceLock.lock();
            if (!this.lock.tryAcquire()) {
                this.threadThatFailedToAcquire = Thread.currentThread();
                released = true;
                this.stackTraceLock.unlock();
                try {
                    this.lock.acquire();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw this.fullException;
            }
        } finally {
            if (!released) {
                this.stackTraceLock.unlock();
            }
        }
    }

    public void checkAndUnlock() {
        try {
            this.stackTraceLock.lock();
            Thread failed = this.threadThatFailedToAcquire;
            if (failed != null) {
                ReportedException report = makeThreadingException(this.name, failed);
                this.fullException = report;
                this.lock.release();
                throw report;
            }
            this.lock.release();
        } finally {
            this.stackTraceLock.unlock();
        }
    }

    public static ReportedException makeThreadingException(String name, Thread thread) {
        return new ReportedException("Accessing " + name + " from multiple threads: " + Thread.currentThread().getName() + " and " + thread.getName());
    }
}

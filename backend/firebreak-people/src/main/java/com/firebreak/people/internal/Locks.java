package com.firebreak.people.internal;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** Striped in-process locks. The database constraints stay the last line of defence when several nodes race. */
public final class Locks {

    private final ReentrantLock[] stripes;

    public Locks(int size) {
        stripes = new ReentrantLock[size];
        for (int i = 0; i < size; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    public <T> T with(Object key, Supplier<T> work) {
        ReentrantLock lock = stripes[Math.floorMod(key.hashCode(), stripes.length)];
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }

    public void run(Object key, Runnable work) {
        with(key, () -> {
            work.run();
            return null;
        });
    }
}

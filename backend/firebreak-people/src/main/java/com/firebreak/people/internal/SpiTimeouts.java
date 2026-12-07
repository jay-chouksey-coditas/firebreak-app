package com.firebreak.people.internal;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Runs an SPI call on a virtual thread and gives up after the timeout (3 s by default, NFR-04), so a failed tool or
 * channel still leaves time for the fallback inside the 10 s dispatch budget.
 */
public class SpiTimeouts {

    public static final Duration DEFAULT = Duration.ofSeconds(3);

    private final Duration timeout;

    public SpiTimeouts() {
        this(DEFAULT);
    }

    public SpiTimeouts(Duration timeout) {
        this.timeout = timeout;
    }

    /** Thrown when the call did not finish in time. */
    public static class TimedOut extends RuntimeException {
        public TimedOut(String message) {
            super(message);
        }
    }

    public Duration timeout() {
        return timeout;
    }

    /** @throws TimedOut after the timeout; an unchecked exception of the call is rethrown as it is */
    public <T> T call(Supplier<T> call) {
        // not try-with-resources: close() would wait for a hanging call
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Future<T> future = executor.submit(call::get);
            try {
                return future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                throw new TimedOut("Call did not finish in " + timeout.toMillis() + " ms");
            } catch (InterruptedException e) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw new TimedOut("Interrupted");
            } catch (ExecutionException e) {
                if (e.getCause() instanceof RuntimeException r) {
                    throw r;
                }
                throw new IllegalStateException(e.getCause());
            }
        } finally {
            executor.shutdown();
        }
    }
}

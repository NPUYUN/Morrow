package com.mall4j.cloud.common.database.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Coalesces hints to scan a durable outbox. One active scan and one queued rescan
 * suffice even when a commit races with an empty read. No business data lives here.
 */
public final class OutboxWakeup implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(OutboxWakeup.class);
    private final ThreadPoolExecutor executor;
    private final BooleanSupplier deliverBatch;

    public OutboxWakeup(String name, BooleanSupplier deliverBatch) {
        this.deliverBatch = deliverBatch;
        executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), task -> {
                    // A committed dispatch must not inherit request credentials or a transaction.
                    Thread worker = new Thread(null, task, name, 0, false);
                    worker.setDaemon(true);
                    return worker;
                }, new ThreadPoolExecutor.DiscardPolicy());
    }

    public void signal() {
        // Only redundant scans (or shutdown) are discarded. Never run RPCs on the commit thread.
        executor.execute(this::scan);
    }

    private void scan() {
        try {
            // An acknowledgement can expose the next version even on a short page.
            if (deliverBatch.getAsBoolean()) signal();
        } catch (RuntimeException failure) {
            log.warn("Outbox scan {} awaits scheduled recovery ({})",
                    Thread.currentThread().getName(), failure.getClass().getSimpleName());
        }
    }

    @Override public void close() {
        executor.shutdown();
    }
}

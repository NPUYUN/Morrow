package com.mall4j.cloud.order.service.checkout;

import io.seata.core.context.RootContext;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;

/** Runs bounded, read-only policy calls with only the Seata transaction identifier. */
@Component
public class CheckoutPolicyReadExecutor {
    private final ThreadPoolExecutor executor;
    private final long timeoutMillis;

    public CheckoutPolicyReadExecutor() { this(128, 3000); }

    CheckoutPolicyReadExecutor(int maxThreads, long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
        executor = new ThreadPoolExecutor(maxThreads, maxThreads, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), runnable -> {
                Thread thread = new Thread(null, runnable, "checkout-policy-read", 0, false);
                thread.setDaemon(true);
                return thread;
            }, new AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
    }

    public long deadlineNanos() { return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis); }

    public <T> T await(Future<T> task, long deadline) throws InterruptedException, ExecutionException, TimeoutException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new TimeoutException("Policy read deadline exceeded");
        return task.get(remaining, TimeUnit.NANOSECONDS);
    }

    public <T> Future<T> submit(Callable<T> read) {
        String xid = RootContext.getXID();
        FutureTask<T> task = new FutureTask<>(() -> {
            String previousXid = RootContext.getXID();
            boolean changedXid = !java.util.Objects.equals(previousXid, xid);
            try {
                if (changedXid) {
                    if (previousXid != null) RootContext.unbind();
                    if (xid != null) RootContext.bind(xid);
                }
                // The public shop endpoint needs no user token. Never retain a servlet request
                // beyond its lifetime or forward its Authorization header from this worker.
                RequestContextHolder.resetRequestAttributes();
                return read.call();
            } finally {
                RequestContextHolder.resetRequestAttributes();
                if (changedXid) {
                    if (RootContext.getXID() != null) RootContext.unbind();
                    if (previousXid != null) RootContext.bind(previousXid);
                }
            }
        });
        executor.execute(task);
        return task;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}

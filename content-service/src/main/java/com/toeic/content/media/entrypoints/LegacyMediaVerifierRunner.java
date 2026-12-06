package com.toeic.content.media.entrypoints;

import com.toeic.content.media.core.LegacyVerificationResult;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

/**
 * Startup-safe background trigger for the M1 legacy media verifier.
 *
 * <p>Returns immediately on {@link ApplicationReadyEvent} and executes bounded passes on a
 * single daemon background thread. Reschedules automatically while {@code hasMore} is true
 * until all pending legacy items are verified or the application shuts down.
 */
public class LegacyMediaVerifierRunner {
    private static final Logger log = LoggerFactory.getLogger(LegacyMediaVerifierRunner.class);

    private final Supplier<LegacyVerificationResult> verifyAction;
    private final Duration continueDelay;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public LegacyMediaVerifierRunner(
            Supplier<LegacyVerificationResult> verifyAction,
            Duration continueDelay) {
        this.verifyAction = Objects.requireNonNull(verifyAction, "verifyAction");
        this.continueDelay = Objects.requireNonNull(continueDelay, "continueDelay");
        if (continueDelay.isNegative() || continueDelay.isZero()) {
            throw new IllegalArgumentException("continueDelay must be > 0");
        }
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "quiz-media-legacy-verifier");
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (closed.get()) {
            return;
        }
        executor.execute(this::runPassSafely);
    }

    private void runPassSafely() {
        if (closed.get() || Thread.currentThread().isInterrupted()) {
            return;
        }
        try {
            LegacyVerificationResult result = verifyAction.get();
            if (result != null && result.hasMore() && !closed.get()) {
                executor.schedule(this::runPassSafely, continueDelay.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (RuntimeException ex) {
            log.warn("Legacy media M1 background verification pass failed; startup remains unaffected: {}",
                    ex.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        if (closed.compareAndSet(false, true)) {
            executor.shutdownNow();
        }
    }
}

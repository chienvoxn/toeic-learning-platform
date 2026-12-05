package com.toeic.content.importing.entrypoints;

import com.toeic.content.importing.service.ExamImportReconciler;
import com.toeic.content.importing.service.ExamImportSweeper;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

public final class ExamImportRecoveryScheduler {
    private static final Logger log = LoggerFactory.getLogger(ExamImportRecoveryScheduler.class);

    private final ExamImportSweeper sweeper;
    private final ExamImportReconciler reconciler;

    public ExamImportRecoveryScheduler(ExamImportSweeper sweeper, ExamImportReconciler reconciler) {
        this.sweeper = sweeper;
        this.reconciler = reconciler;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverOnStartup() {
        try {
            sweeper.sweep();
        } catch (RuntimeException ex) {
            log.warn("Exam import startup recovery sweep failed; scheduled sweep will retry: {}", ex.getMessage());
        }
    }

    @Scheduled(
            fixedDelayString = "${import.exam.sweeper-interval-seconds}",
            initialDelayString = "${import.exam.sweeper-interval-seconds}",
            timeUnit = TimeUnit.SECONDS)
    public void scheduledSweep() {
        sweeper.sweep();
    }

    @Scheduled(
            fixedDelayString = "${import.exam.reconcile-interval-seconds}",
            initialDelayString = "${import.exam.reconcile-interval-seconds}",
            timeUnit = TimeUnit.SECONDS)
    public void scheduledReconcile() {
        reconciler.reconcile();
    }
}

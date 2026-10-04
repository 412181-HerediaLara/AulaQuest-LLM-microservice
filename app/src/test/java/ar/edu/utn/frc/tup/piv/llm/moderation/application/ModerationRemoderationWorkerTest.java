package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * H06-01/H06-04: el worker reclama trabajos, los re-clasifica, inserta la decisión final con
 * {@code supersedes_id} y emite el veredicto diferido. Idempotente: no duplica si ya hay final.
 * H06-02: backoff exponencial, contador de FAILED y gauge de la cola.
 */
class ModerationRemoderationWorkerTest {

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final ModerationDecisionRepositoryPort decisionRepository = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationEventPublisherPort eventPublisher = mock(ModerationEventPublisherPort.class);
    private final RoundRobinModerationRouter router = mock(RoundRobinModerationRouter.class);
    private final SeverityClassifier severity = new SeverityClassifier(Map.of(
            "default", new SeverityThresholds(0.5, 0.85),
            "omni", new SeverityThresholds(0.5, 0.85)));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ModerationRemoderationWorker worker =
            new ModerationRemoderationWorker(
                    new ModerationRemoderationWorker.Storage(queue, decisionRepository,
                            org.springframework.transaction.support.TransactionOperations.withoutTransaction()),
                    eventPublisher,
                    new ModerationRemoderationWorker.Classifiers(router, severity),
                    new ModerationRemoderationWorker.QueueSettings(10, 5, 5000, 60000), meters,
                    new ModerationFailClosedResolver(decisionRepository, eventPublisher));

    @BeforeEach
    void routerHasProviders() {
        when(router.candidateCount()).thenReturn(1);
    }

    private RemoderationWorkItem item(long id, int attempts) {
        return new RemoderationWorkItem(id, "msg-" + id, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "sos un pelotudo", List.of(), attempts);
    }

    @Test
    void reModeratesInsertsSupersedingAndEmitsEvent() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 0)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class)))
                .thenReturn(Optional.of(ClassificationResult.block("OFFENSIVE", 0.9, "omni")));
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        verify(decisionRepository).insertSuperseding(
                org.mockito.ArgumentMatchers.eq("msg-1"), any(), any(), any(), any());
        verify(eventPublisher).publishDecisionResolved(any(ModerationDecisionResolvedEvent.class));
        verify(queue).markDone(1);
    }

    @Test
    void doesNotReModerateWhenFinalDecisionExists() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 0)));
        when(decisionRepository.findLatestByKey("msg-1"))
                .thenReturn(Optional.of(ModerationDecision.allow("msg-1", new ModerationDecision.ClassifierRun("CLEAN", "omni", 10), "h", "BAJA")));

        worker.processQueue();

        verify(decisionRepository, never()).insertSuperseding(any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publishDecisionResolved(any());
        verify(queue).markDone(1);
    }

    @Test
    void schedulesRetryWhenNoProviderResolves() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 1)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.empty());

        worker.processQueue();

        verify(queue).scheduleRetry(1, 5000);
        verify(queue, never()).markDone(1);
    }

    @Test
    void marksFailedWhenAttemptsExhausted() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 5)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.empty());
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        verify(queue).markFailed(1);
        verify(queue, never()).scheduleRetry(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void doesNothingWhenQueueEmpty() {
        when(queue.claimNext(10)).thenReturn(List.of());

        worker.processQueue();

        verify(queue, never()).markDone(org.mockito.ArgumentMatchers.anyLong());
        verify(queue, never()).markFailed(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void emitsEventWithFinalDecisionFields() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 0)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class)))
                .thenReturn(Optional.of(ClassificationResult.block("OFFENSIVE", 0.9, "omni")));
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        var captor = org.mockito.ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(eventPublisher).publishDecisionResolved(captor.capture());
        assertThat(captor.getValue().messageId()).isEqualTo("msg-1");
        assertThat(captor.getValue().decision()).isEqualTo("BLOCK");
        assertThat(captor.getValue().severity()).isEqualTo("ALTA"); // score 0.9 >= 0.85
    }

    /** The deferred verdict of an ALLOW points to the stored row, not to an invented id. */
    @Test
    void allowEventCarriesTheStoredDecisionId() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 0)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.of(ClassificationResult.allow("omni")));
        var stored = org.mockito.ArgumentCaptor.forClass(ModerationDecision.class);
        when(decisionRepository.insertSuperseding(any(), stored.capture(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        var event = org.mockito.ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(eventPublisher).publishDecisionResolved(event.capture());
        assertThat(stored.getValue().getIncidentId()).isNotNull();
        assertThat(event.getValue().decisionId()).isEqualTo(stored.getValue().getIncidentId());
    }

    /** BAJA means "chat publishes": a flagged result under the MEDIA threshold resolves to ALLOW. */
    @Test
    void flaggedBelowMediaThresholdResolvesToAllowBaja() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 0)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class)))
                .thenReturn(Optional.of(ClassificationResult.block("harassment", 0.3, "omni")));
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        var event = org.mockito.ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(eventPublisher).publishDecisionResolved(event.capture());
        assertThat(event.getValue().decision()).isEqualTo("ALLOW");
        assertThat(event.getValue().severity()).isEqualTo("BAJA");
    }

    /** Final decision, deferred verdict and DONE commit together: a crash in between must not lose the verdict. */
    @Test
    void finalDecisionEventAndDoneRunInOneTransaction() {
        java.util.concurrent.atomic.AtomicBoolean inTx = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.List<String> stepsInTx = new java.util.ArrayList<>();
        org.springframework.transaction.support.TransactionOperations tx = new org.springframework.transaction.support.TransactionOperations() {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                inTx.set(true);
                try {
                    return action.doInTransaction(null);
                } finally {
                    inTx.set(false);
                }
            }
        };
        ModerationRemoderationWorker transactional = new ModerationRemoderationWorker(
                new ModerationRemoderationWorker.Storage(queue, decisionRepository, tx), eventPublisher,
                new ModerationRemoderationWorker.Classifiers(router, severity),
                new ModerationRemoderationWorker.QueueSettings(10, 5, 5000, 60000), new SimpleMeterRegistry(),
                new ModerationFailClosedResolver(decisionRepository, eventPublisher));
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 0)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class)))
                .thenAnswer(inv -> {
                    assertThat(inTx).as("the provider call stays outside the transaction").isFalse();
                    return Optional.of(ClassificationResult.block("OFFENSIVE", 0.9, "omni"));
                });
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            if (inTx.get()) {
                stepsInTx.add("insert");
            }
            return inv.getArgument(1);
        });
        org.mockito.Mockito.doAnswer(inv -> inTx.get() && stepsInTx.add("event"))
                .when(eventPublisher).publishDecisionResolved(any());
        org.mockito.Mockito.doAnswer(inv -> inTx.get() && stepsInTx.add("done")).when(queue).markDone(1);

        transactional.processQueue();

        assertThat(stepsInTx).containsExactly("insert", "event", "done");
    }

    @Test
    void retryDelayDoublesOnEveryAttempt() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 1), item(2, 2), item(3, 3)));
        when(decisionRepository.findLatestByKey(any())).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.empty());

        worker.processQueue();

        verify(queue).scheduleRetry(1, 5000);
        verify(queue).scheduleRetry(2, 10000);
        verify(queue).scheduleRetry(3, 20000);
    }

    @Test
    void retryDelayIsCapped() {
        assertThat(worker.backoffMillis(3)).isEqualTo(40000);
        assertThat(worker.backoffMillis(4)).isEqualTo(60000);
        assertThat(worker.backoffMillis(30)).isEqualTo(60000);
    }

    @Test
    void failedJobsAreCounted() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 5), item(2, 5)));
        when(decisionRepository.findLatestByKey(any())).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.empty());
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isEqualTo(2.0);
    }

    @Test
    void pendingGaugeReadsTheQueueSize() {
        when(queue.pendingCount()).thenReturn(7L);

        assertThat(meters.get("llm.moderation.queue.pending").gauge().value()).isEqualTo(7.0);
    }

    /** An unexpected error in one job counts as an attempt and the rest of the batch still runs. */
    @Test
    void unexpectedErrorCountsAsAttemptAndDoesNotStopTheBatch() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 1), item(2, 1)));
        when(decisionRepository.findLatestByKey("msg-1")).thenThrow(new IllegalStateException("db down"));
        when(decisionRepository.findLatestByKey("msg-2")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class)))
                .thenReturn(Optional.of(ClassificationResult.allow("omni")));
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        verify(queue).scheduleRetry(1, 5000);
        verify(queue).markDone(2);
    }

    /** If another worker already stored the final row, ours returns theirs: no duplicate event. */
    @Test
    void doesNotEmitTheEventWhenAnotherWorkerStoredTheFinalRow() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 0)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class)))
                .thenReturn(Optional.of(ClassificationResult.block("OFFENSIVE", 0.9, "omni")));
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenReturn(ModerationDecision.verdict("msg-1", "omni", 5, "h",
                        ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity.ALTA));

        worker.processQueue();

        verify(eventPublisher, never()).publishDecisionResolved(any());
        verify(queue).markDone(1);
    }

    /** Out of attempts: the held message is closed with a default BLOCK/MEDIA, not left PENDING forever. */
    @Test
    void exhaustedAttemptsCloseTheMessageWithADefaultBlockAndTheVerdictEvent() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 5)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.of(
                ModerationDecision.pending("msg-1", "ENGINE_UNAVAILABLE", "none", 5, "hash-1")));
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.empty());
        var stored = org.mockito.ArgumentCaptor.forClass(ModerationDecision.class);
        when(decisionRepository.insertSuperseding(any(), stored.capture(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        worker.processQueue();

        assertThat(stored.getValue().getDecision())
                .isEqualTo(ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum.BLOCK);
        assertThat(stored.getValue().getSeverity()).isEqualTo("MEDIA");
        assertThat(stored.getValue().getContentHash()).isEqualTo("hash-1");
        assertThat(stored.getValue().getDegradationReason()).isEqualTo("CONTEXTUAL_UNAVAILABLE");
        var event = org.mockito.ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(eventPublisher).publishDecisionResolved(event.capture());
        assertThat(event.getValue().decision()).isEqualTo("BLOCK");
        assertThat(event.getValue().severity()).isEqualTo("MEDIA");
        verify(queue).markFailed(1);
    }

    /** The retry budget outlives the old 75 s window: the 5th attempt is still retried, with the doubled delay. */
    @Test
    void keepsRetryingPastTheOldSeventyFiveSecondWindow() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 5)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.empty());
        ModerationRemoderationWorker generous = new ModerationRemoderationWorker(
                new ModerationRemoderationWorker.Storage(queue, decisionRepository,
                        org.springframework.transaction.support.TransactionOperations.withoutTransaction()),
                eventPublisher, new ModerationRemoderationWorker.Classifiers(router, severity),
                new ModerationRemoderationWorker.QueueSettings(10, 288, 5000, 300000), new SimpleMeterRegistry(),
                new ModerationFailClosedResolver(decisionRepository, eventPublisher));

        generous.processQueue();

        verify(queue).scheduleRetry(1, 80000);
        verify(queue, never()).markFailed(1);
        verify(eventPublisher, never()).publishDecisionResolved(any());
    }

    /** No provider configured: nothing to re-moderate with, so the queue is not even claimed. */
    @Test
    void doesNotClaimWhenNoProviderIsConfigured() {
        when(router.candidateCount()).thenReturn(0);

        worker.processQueue();
        worker.processQueue();

        verify(queue, never()).claimNext(org.mockito.ArgumentMatchers.anyInt());
    }

    /** A database failure while recording the failure must not abort the rest of the batch. */
    @Test
    void aFailureWhileRecordingTheFailureDoesNotStopTheBatch() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 1), item(2, 1)));
        when(decisionRepository.findLatestByKey(any())).thenReturn(Optional.empty());
        when(router.classify(any(ClassificationRequest.class))).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new IllegalStateException("db down")).when(queue).scheduleRetry(1, 5000);

        worker.processQueue();

        verify(queue).scheduleRetry(2, 5000);
    }

    /** Each failed job is recorded exactly once, even when the job itself threw. */
    @Test
    void aJobThatThrowsIsRecordedAsFailedOnlyOnce() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 1)));
        when(decisionRepository.findLatestByKey("msg-1")).thenThrow(new IllegalStateException("db down"));

        worker.processQueue();

        verify(queue, org.mockito.Mockito.times(1)).scheduleRetry(1, 5000);
    }

    /** Must fail if a message that already had a verdict is counted as FAILED: the alert metric would lie. */
    @Test
    void exhaustedAttemptsOnAnAlreadyResolvedMessageCloseDoneAndAreNotCounted() {
        when(queue.claimNext(10)).thenReturn(List.of(item(1, 5)));
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.of(
                ModerationDecision.allow("msg-1", new ModerationDecision.ClassifierRun("CLEAN", "omni", 3), "h", "BAJA")));

        worker.processQueue();

        verify(queue).markDone(1);
        verify(queue, never()).markFailed(1);
        verify(eventPublisher, never()).publishDecisionResolved(any());
        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isZero();
    }
}

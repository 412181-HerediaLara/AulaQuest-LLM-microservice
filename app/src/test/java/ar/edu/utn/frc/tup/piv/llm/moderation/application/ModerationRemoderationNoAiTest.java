package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pruebas unitarias para AC-14: Re-moderación sin IA (FR-062).
 * Con curso sin IA (NO_AI y UNKNOWN): router/clasificador 0 invocaciones,
 * THREAT/INSULT -> BLOCK deterministic, NONE -> ALLOW deterministic con métrica,
 * SELF_HARM -> FAILED + EXPIRED (revisión del docente) sin llamar al modelo.
 * Con AI_ENABLED o sin curso: comportamiento actual (invoca router).
 */
class ModerationRemoderationNoAiTest {

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final ModerationDecisionRepositoryPort decisionRepository = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationEventPublisherPort eventPublisher = mock(ModerationEventPublisherPort.class);
    private final RoundRobinModerationRouter router = mock(RoundRobinModerationRouter.class);
    private final FallbackModerationPort fallback = mock(FallbackModerationPort.class);
    private final CourseAiModePort modes = mock(CourseAiModePort.class);
    private final CourseAiGuard guard = new CourseAiGuard(modes);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private final SeverityClassifier severity = new SeverityClassifier(Map.of(
            "default", new SeverityThresholds(0.5, 0.85),
            "omni", new SeverityThresholds(0.5, 0.85)));

    private final ModerationRemoderationWorker worker = workerWithNoAiSupport();

    private ModerationRemoderationWorker workerWithNoAiSupport() {
        ModerationRemoderationWorker created =
            new ModerationRemoderationWorker(
                    new ModerationRemoderationWorker.Storage(
                            queue,
                            decisionRepository,
                            org.springframework.transaction.support.TransactionOperations.withoutTransaction()),
                    eventPublisher,
                    new ModerationRemoderationWorker.Classifiers(router),
                    new ModerationRemoderationWorker.QueueSettings(10, 5, 5000, 60000),
                    meterRegistry);
        created.setNoAiSupport(guard, fallback);
        return created;
    }

    private final UUID cohortId = UUID.fromString("22222222-3333-4444-5555-666666666666");

    @BeforeEach
    void setUp() {
        when(router.candidateCount()).thenReturn(1);
        when(fallback.active()).thenReturn(true);
        when(decisionRepository.insertSuperseding(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));
    }

    private RemoderationWorkItem item(long id, String candidate, String courseId) {
        return new RemoderationWorkItem(
                id,
                "msg-" + id,
                new RemoderationWorkItem.Origin(courseId, "alumno-1"),
                candidate,
                List.of(),
                0);
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void reModerateThreatResolvesBlockAltaWithoutRouter(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(queue.claimNext(1)).thenReturn(List.of(item(1, "te voy a matar", cohortId.toString()))).thenReturn(List.of());
        when(decisionRepository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(fallback.evaluate("te voy a matar")).thenReturn(FallbackVerdict.THREAT);

        worker.processQueue();
        if (mode == CourseAiMode.UNKNOWN) {
            verify(router, never()).route(any());
            verify(queue, never()).markDone(org.mockito.ArgumentMatchers.anyLong());
            return;
        }

        verify(router, never()).route(any(ClassificationRequest.class));
        verify(decisionRepository).insertSuperseding(
                org.mockito.ArgumentMatchers.eq("msg-1"), any(), any(), any(), any());
        ArgumentCaptor<ModerationDecisionResolvedEvent> captor =
                ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(eventPublisher).publishDecisionResolved(captor.capture());
        assertThat(captor.getValue().decision()).isEqualTo("BLOCK");
        assertThat(captor.getValue().severity()).isEqualTo("HIGH");
        assertThat(captor.getValue().category()).isEqualTo("THREAT");
        verify(queue).markDone(1);
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void reModerateInsultResolvesBlockMediaWithoutRouter(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(queue.claimNext(1)).thenReturn(List.of(item(2, "sos un idiota", cohortId.toString()))).thenReturn(List.of());
        when(decisionRepository.findLatestByKey("msg-2")).thenReturn(Optional.empty());
        when(fallback.evaluate("sos un idiota")).thenReturn(FallbackVerdict.INSULT);

        worker.processQueue();
        if (mode == CourseAiMode.UNKNOWN) {
            verify(router, never()).route(any());
            verify(queue, never()).markDone(org.mockito.ArgumentMatchers.anyLong());
            return;
        }

        verify(router, never()).route(any(ClassificationRequest.class));
        verify(decisionRepository).insertSuperseding(
                org.mockito.ArgumentMatchers.eq("msg-2"), any(), any(), any(), any());
        ArgumentCaptor<ModerationDecisionResolvedEvent> captor =
                ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(eventPublisher).publishDecisionResolved(captor.capture());
        assertThat(captor.getValue().decision()).isEqualTo("BLOCK");
        assertThat(captor.getValue().severity()).isEqualTo("MEDIUM");
        assertThat(captor.getValue().category()).isEqualTo("OFFENSIVE");
        verify(queue).markDone(2);
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void reModerateNoneResolvesAllowDeterministicWithMetric(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(queue.claimNext(1)).thenReturn(List.of(item(3, "hola profe", cohortId.toString()))).thenReturn(List.of());
        when(decisionRepository.findLatestByKey("msg-3")).thenReturn(Optional.empty());
        when(fallback.evaluate("hola profe")).thenReturn(FallbackVerdict.NONE);

        worker.processQueue();
        if (mode == CourseAiMode.UNKNOWN) {
            verify(router, never()).route(any());
            verify(queue, never()).markDone(org.mockito.ArgumentMatchers.anyLong());
            return;
        }

        verify(router, never()).route(any(ClassificationRequest.class));
        verify(decisionRepository).insertSuperseding(
                org.mockito.ArgumentMatchers.eq("msg-3"), any(), any(), any(), any());
        ArgumentCaptor<ModerationDecisionResolvedEvent> captor =
                ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(eventPublisher).publishDecisionResolved(captor.capture());
        assertThat(captor.getValue().decision()).isEqualTo("ALLOW");
        assertThat(captor.getValue().severity()).isEqualTo("LOW");
        verify(queue).markDone(3);

        double count = meterRegistry
                .get("llm.moderation.no_ai.unverified")
                .tag("course_cohort_id", "all")
                .counter()
                .count();
        assertThat(count).isEqualTo(1.0);
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void reModerateSelfHarmGoesToTheTeacherWithoutCallingRouter(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(queue.claimNext(1)).thenReturn(List.of(item(4, "me quiero lastimar", cohortId.toString()))).thenReturn(List.of());
        when(decisionRepository.findLatestByKey("msg-4")).thenReturn(
                Optional.empty(),
                Optional.of(ModerationDecision.pending("msg-4", "ENGINE_UNAVAILABLE", "none", 0L, "h")));
        when(fallback.evaluate("me quiero lastimar")).thenReturn(FallbackVerdict.SELF_HARM);

        worker.processQueue();
        if (mode == CourseAiMode.UNKNOWN) {
            verify(router, never()).route(any());
            verify(queue, never()).markDone(org.mockito.ArgumentMatchers.anyLong());
            return;
        }

        verify(router, never()).route(any(ClassificationRequest.class));
        verify(decisionRepository, never()).insertSuperseding(any(), any(), any(), any(), any());
        verify(eventPublisher, never()).publishDecisionResolved(any());
        verify(eventPublisher).publishDecisionExpired(any());
        verify(queue).markFailed(4);
        assertThat(meterRegistry.get("llm.moderation.queue.failed").counter().count())
                .as("también cuenta para la alerta de FAILED").isEqualTo(1.0);
    }

    @Test
    void reModerateAiEnabledCallsRouter() {
        when(modes.modeOf(cohortId)).thenReturn(CourseAiMode.AI_ENABLED);
        when(queue.claimNext(1)).thenReturn(List.of(item(5, "sos un pelotudo", cohortId.toString()))).thenReturn(List.of());
        when(decisionRepository.findLatestByKey("msg-5")).thenReturn(Optional.empty());
        when(router.route(any(ClassificationRequest.class)))
                .thenReturn(new RoundRobinModerationRouter.Routing(severity.assess(ClassificationResult.block("OFFENSIVE", 0.9, "omni")), false));

        worker.processQueue();

        verify(router, times(1)).route(any(ClassificationRequest.class));
        verify(decisionRepository).insertSuperseding(
                org.mockito.ArgumentMatchers.eq("msg-5"), any(), any(), any(), any());
        verify(eventPublisher).publishDecisionResolved(any(ModerationDecisionResolvedEvent.class));
        verify(queue).markDone(5);
    }

    @Test
    void reModerateNullOrNonUuidCourseCallsRouter() {
        when(queue.claimNext(1)).thenReturn(List.of(
                item(6, "mensaje sin curso", null),
                item(7, "mensaje con texto", "not-a-uuid"))).thenReturn(List.of());
        when(decisionRepository.findLatestByKey(any())).thenReturn(Optional.empty());
        when(router.route(any(ClassificationRequest.class)))
                .thenReturn(new RoundRobinModerationRouter.Routing(severity.assess(ClassificationResult.allow("omni")), false));

        worker.processQueue();

        verify(router).route(any(ClassificationRequest.class));
        verify(queue).markDone(6);
        verify(queue).scheduleRetry(org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.anyLong());
    }
}

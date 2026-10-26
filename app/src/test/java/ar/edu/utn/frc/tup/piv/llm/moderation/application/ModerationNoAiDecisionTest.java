package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter.Routing;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pruebas unitarias para AC-14: Moderación sin IA (FR-060, FR-061).
 * Con curso sin IA (NO_AI y UNKNOWN): router/clasificador 0 invocaciones,
 * THREAT/INSULT -> BLOCK deterministic, SELF_HARM -> PENDING sin re-moderación con modelo,
 * NONE -> ALLOW deterministic con log y métrica interna registrada.
 * Con AI_ENABLED o sin curso: comportamiento actual (invoca router).
 */
class ModerationNoAiDecisionTest {

    private final ModerationDecisionRepositoryPort repository = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final RoundRobinModerationRouter router = mock(RoundRobinModerationRouter.class);
    private final FallbackModerationPort fallback = mock(FallbackModerationPort.class);
    private final CourseAiModePort modes = mock(CourseAiModePort.class);
    private final CourseAiGuard guard = new CourseAiGuard(modes);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final ModerationMetricsService metricsService = new ModerationMetricsService(null, meterRegistry);

    private final SeverityClassifier severity = new SeverityClassifier(Map.of(
            "default", new SeverityThresholds(0.5, 0.85),
            "fake", new SeverityThresholds(0.5, 0.85)));

    private final ModerationCandidateDecisionService service =
            new ModerationCandidateDecisionService(
                    repository, queue, router, fallback, guard, metricsService);

    private final UUID cohortId = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @BeforeEach
    void setUp() {
        when(repository.insertCandidate(any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private ModerationDecisionCommand command(String candidate, String courseId) {
        return new ModerationDecisionCommand(
                "msg-1",
                courseId,
                new ModerationDecisionCommand.Sender("student", null),
                candidate,
                Map.of(),
                List.of());
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void threatProducesBlockAltaDeterministicWithoutRouter(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(fallback.evaluate("te voy a matar")).thenReturn(FallbackVerdict.THREAT);

        ModerationDecision decision = service.decideCandidate(command("te voy a matar", cohortId.toString()));

        if (mode == CourseAiMode.UNKNOWN) {
            assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
            verify(router, never()).route(any());
            verify(queue).enqueue(any(), anyInt());
            return;
        }

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("ALTA");
        assertThat(decision.getCategory()).isEqualTo("THREAT");
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        verify(router, never()).route(any());
        verify(queue, never()).enqueue(any(), anyInt());
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void insultProducesBlockMediaDeterministicWithoutRouter(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(fallback.evaluate("sos un idiota")).thenReturn(FallbackVerdict.INSULT);

        ModerationDecision decision = service.decideCandidate(command("sos un idiota", cohortId.toString()));

        if (mode == CourseAiMode.UNKNOWN) {
            assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
            verify(router, never()).route(any());
            verify(queue).enqueue(any(), anyInt());
            return;
        }

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(decision.getSeverity()).isEqualTo("MEDIA");
        assertThat(decision.getCategory()).isEqualTo("OFFENSIVE");
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        verify(router, never()).route(any());
        verify(queue, never()).enqueue(any(), anyInt());
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void selfHarmProducesPendingWithoutQueueingRemoderation(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(fallback.evaluate("me quiero lastimar")).thenReturn(FallbackVerdict.SELF_HARM);
        when(fallback.alertsSelfHarm()).thenReturn(true);

        ModerationDecision decision = service.decideCandidate(command("me quiero lastimar", cohortId.toString()));

        if (mode == CourseAiMode.UNKNOWN) {
            assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
            verify(router, never()).route(any());
            verify(queue).enqueue(any(), anyInt());
            return;
        }

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        assertThat(decision.getCategory()).isEqualTo("SELF_HARM");
        verify(router, never()).route(any());
        verify(queue, never()).enqueue(any(), anyInt());
    }

    @ParameterizedTest
    @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
    void noneProducesAllowDeterministicWithInternalMetric(CourseAiMode mode) {
        when(modes.modeOf(cohortId)).thenReturn(mode);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(fallback.evaluate("hola profe")).thenReturn(FallbackVerdict.NONE);

        ModerationDecision decision = service.decideCandidate(command("hola profe", cohortId.toString()));

        if (mode == CourseAiMode.UNKNOWN) {
            assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
            verify(router, never()).route(any());
            verify(queue).enqueue(any(), anyInt());
            return;
        }

        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(decision.getSeverity()).isEqualTo("BAJA");
        assertThat(decision.getClassifierUsed()).isEqualTo("deterministic");
        assertThat(decision.getIncidentId()).isNotNull();
        verify(router, never()).route(any());
        verify(queue, never()).enqueue(any(), anyInt());

        double count = meterRegistry
                .get("llm.moderation.no_ai.unverified")
                .tag("course_cohort_id", "all")
                .counter()
                .count();
        assertThat(count).isEqualTo(1.0);
    }

    @Test
    void aiEnabledCallsRouterNormalPath() {
        when(modes.modeOf(cohortId)).thenReturn(CourseAiMode.AI_ENABLED);
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(
                new Routing(severity.assess(ClassificationResult.allow("fake")), false));

        ModerationDecision decision = service.decideCandidate(command("hola profe", cohortId.toString()));


        assertThat(decision.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        assertThat(decision.getClassifierUsed()).isEqualTo("fake");
        verify(router, times(1)).route(any());
    }

    @Test
    void nonUuidOrNullCourseCallsRouterNormalPath() {
        when(repository.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        when(router.route(any())).thenReturn(
                new Routing(severity.assess(ClassificationResult.allow("fake")), false));

        ModerationDecision decision1 = service.decideCandidate(command("hola staff", null));
        assertThat(decision1.getDecision()).isEqualTo(ModerationDecisionEnum.ALLOW);
        verify(router, times(1)).route(any());

        ModerationDecision decision2 = service.decideCandidate(command("hola general", "not-a-uuid"));
        assertThat(decision2.getDecision()).isEqualTo(ModerationDecisionEnum.PENDING);
        verify(router, times(1)).route(any());
    }
}

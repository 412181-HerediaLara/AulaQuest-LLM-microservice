package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * AC-11: ShadowRun / ShadowEvaluationRunner no invoca al modelo en cohortes sin IA.
 * Sin IA (NO_AI, UNKNOWN) marca la corrida fallida con failure_code=AI_DISABLED.
 * Con IA (AI_ENABLED) corre normalmente dentro de AiCallScope con la cohorte.
 */
@DisplayName("ShadowEvaluationRunner — Modo sin IA (AC-11)")
class ShadowEvaluationRunnerAiDisabledTest {

  private static final String SCORES =
      "{\"autonomy\":70,\"clarity\":70,\"progression\":70,\"compliance\":70,\"efficiency\":70}";

  private final ObjectMapper mapper = new ObjectMapper();
  private final ShadowRunStore store = mock(ShadowRunStore.class);
  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final ShadowSampleSource source = mock(ShadowSampleSource.class);
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final CourseAiGuard guard = new CourseAiGuard(modes);

  private final UUID courseId = UUID.randomUUID();
  private final UUID baselineId = UUID.randomUUID();
  private final UUID candidateId = UUID.randomUUID();
  private final ShadowRun run =
      new ShadowRun(
          new ShadowRun.Identity(
              UUID.randomUUID(), courseId, UUID.randomUUID(), OffsetDateTime.now()),
          new ShadowRun.Configuration(
              baselineId, candidateId, ShadowRun.Source.TUTOR_CONVERSATIONS, null),
          new ShadowRun.Sampling(10, 10),
          new ShadowRun.Status(
              ShadowRun.State.RUNNING, 0, null, null, OffsetDateTime.now(), null));

  private ShadowEvaluationRunner runner;

  @BeforeEach
  void setUp() {
    when(source.source()).thenReturn(ShadowRun.Source.TUTOR_CONVERSATIONS);
    when(store.findById(run.id())).thenReturn(Optional.of(run));
    when(rubrics.weightsAndPrompts(baselineId))
        .thenReturn(rubric("criterio BASELINE", 30, 25, 20, 15, 10));
    when(rubrics.weightsAndPrompts(candidateId))
        .thenReturn(rubric("criterio CANDIDATA", 30, 25, 20, 15, 10));

    runner =
        new ShadowEvaluationRunner(
            store,
            rubrics,
            models,
            List.of(source),
            mapper,
            new ShadowEvaluationRunner.Thresholds(1000, 5, 3, 0.2));
    runner.setGuard(guard);
  }

  @Test
  void aCourseWithNoAiFailsRunWithoutInvokingModel() {
    when(modes.modeOf(courseId)).thenReturn(CourseAiMode.NO_AI);

    runner.execute(run.id());

    verify(store).fail(run.id(), "AI_DISABLED");
    verify(models, never()).invoke(any(), anyString(), anyString(), any());
    verify(store, never()).complete(any(), any());
  }

  @Test
  void anUnknownCourseFailsRunWithoutInvokingModel() {
    when(modes.modeOf(courseId)).thenReturn(CourseAiMode.UNKNOWN);

    runner.execute(run.id());

    verify(store).fail(run.id(), "AI_DISABLED");
    verify(models, never()).invoke(any(), anyString(), anyString(), any());
    verify(store, never()).complete(any(), any());
  }

  @Test
  void aFailingCourseModeCheckFailsRunWithoutInvokingModel() {
    when(modes.modeOf(courseId)).thenThrow(new RuntimeException("courses unavailable"));

    runner.execute(run.id());

    verify(store).fail(run.id(), "AI_DISABLED");
    verify(models, never()).invoke(any(), anyString(), anyString(), any());
    verify(store, never()).complete(any(), any());
  }

  @Test
  void anAiEnabledCourseExecutesInsideAiCallScope() {
    when(modes.modeOf(courseId)).thenReturn(CourseAiMode.AI_ENABLED);
    when(source.load(run)).thenReturn(List.of(sample("c1")));

    AtomicReference<UUID> scopeCourseSeen = new AtomicReference<>();
    AtomicReference<AiCallDomain> scopeDomainSeen = new AtomicReference<>();

    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any()))
        .thenAnswer(inv -> {
          scopeCourseSeen.set(AiCallScope.current().courseCohortId());
          scopeDomainSeen.set(AiCallScope.current().domain());
          return new ModelInvocationResult(SCORES, "fake", "m");
        });

    runner.execute(run.id());

    verify(store, never()).fail(run.id(), "AI_DISABLED");
    verify(store).complete(eq(run.id()), any());
    // La guarda del curso corta antes; cada llamada al modelo es de plataforma (sin curso),
    // para no descontar de la bolsa del curso medido.
    assertThat(scopeCourseSeen.get()).isNull();
    assertThat(scopeDomainSeen.get()).isEqualTo(AiCallDomain.PLATFORM);
  }

  private ShadowSampleSource.Sample sample(String ref) {
    try {
      return new ShadowSampleSource.Sample(
          ref,
          mapper.readTree("[{\"role\":\"STUDENT\",\"content\":\"hola\",\"position\":0}]"),
          mapper.readTree("{\"statement\":\"desafío\"}"),
          null);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private List<RubricDraftService.DimensionInput> rubric(
      String criterion, int a, int c, int p, int co, int e) {
    return List.of(
        dimension(Dimension.AUTONOMY, criterion, a),
        dimension(Dimension.CLARITY, criterion, c),
        dimension(Dimension.PROGRESSION, criterion, p),
        dimension(Dimension.COMPLIANCE, criterion, co),
        dimension(Dimension.EFFICIENCY, criterion, e));
  }

  private RubricDraftService.DimensionInput dimension(Dimension key, String criterion, int weight) {
    return new RubricDraftService.DimensionInput(
        key,
        key.name(),
        criterion,
        new RubricDraftService.Anchors(
            new RubricDraftService.Anchor("bajo", 25, "b"),
            new RubricDraftService.Anchor("medio", 60, "m"),
            new RubricDraftService.Anchor("alto", 90, "a")),
        BigDecimal.valueOf(weight));
  }
}

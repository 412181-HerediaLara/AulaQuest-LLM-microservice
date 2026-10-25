package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.InProcessEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Pruebas de la red de seguridad del AI Gateway por modo de IA de curso (AC-2). */
class GatewayExecutorCourseGuardTest {

  private static final GatewayPolicy FAST =
      new GatewayPolicy(1, Duration.ZERO, 1, 50f, Duration.ofMinutes(1));
  private static final UUID COURSE_ID = UUID.randomUUID();

  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
  private final CourseAiGuard guard =
      new CourseAiGuard(modes, id -> CalibrationPermission.DENIED, inProcess);
  private final GatewayBudget budget = new GatewayBudget();
  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final CircuitBreaker breaker = mock(CircuitBreaker.class);
  private final ProviderBreakers breakers = mock(ProviderBreakers.class);

  @BeforeEach
  void setUp() {
    when(breakers.of(any())).thenReturn(breaker);
    when(breaker.tryAcquirePermission()).thenReturn(true);
    when(inProcess.forCourse(COURSE_ID)).thenReturn(true);
  }

  private GatewayExecutor executor(boolean enforce) {
    GatewayExecutor executor = new GatewayExecutor(FAST, budget, usage, breakers);
    executor.setCourseAiGuard(guard, enforce);
    return executor;
  }

  private static GatewayExecutor.Spec<String> spec(
      ModelFunction function,
      AiCallAttribution attribution,
      Supplier<String> call,
      Consumer<String> validator) {
    return new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(function, "fake", "m"),
        new GatewayExecutor.Execution<>(
            1,
            Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<>(call, ignored -> new int[] {1, 1}, validator)),
        new GatewayExecutor.FailurePolicy(
            "timeout", "failure", ModelTimeoutException::new, false),
        attribution);
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  void runCutsCallsWhenCourseInSpecHasNoAi(CourseAiMode mode) {
    when(modes.modeOf(COURSE_ID)).thenReturn(mode);
    var calls = new AtomicInteger();
    var executor = executor(true);
    var spec =
        spec(
            ModelFunction.EVALUATOR,
            new AiCallAttribution(AiCallDomain.GENERATOR, COURSE_ID, null),
            () -> {
              calls.incrementAndGet();
              return "ok";
            },
            ignored -> {});

    assertThatThrownBy(() -> executor.run(spec))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(
            e -> {
              var ex = (CourseAiDisabledException) e;
              assertThat(ex.courseCohortId()).isEqualTo(COURSE_ID);
              assertThat(ex.domain()).isEqualTo(AiCallDomain.GENERATOR);
              assertThat(ex.getMessage()).isEqualTo("AI disabled for course");
            });

    assertThat(calls.get()).isZero();
    assertThat(usage.recent(10)).isEmpty();
    verifyNoInteractions(breaker);
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  void runTutorCutsCallsWhenCourseInSpecHasNoAi(CourseAiMode mode) {
    when(modes.modeOf(COURSE_ID)).thenReturn(mode);
    var calls = new AtomicInteger();
    var executor = executor(true);
    var spec =
        spec(
            ModelFunction.TUTOR,
            new AiCallAttribution(AiCallDomain.TUTOR, COURSE_ID, null),
            () -> {
              calls.incrementAndGet();
              return "ok";
            },
            ignored -> {});

    assertThatThrownBy(() -> executor.runTutor(spec, obs -> {}))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(
            e -> {
              var ex = (CourseAiDisabledException) e;
              assertThat(ex.courseCohortId()).isEqualTo(COURSE_ID);
              assertThat(ex.domain()).isEqualTo(AiCallDomain.TUTOR);
              assertThat(ex.getMessage()).isEqualTo("AI disabled for course");
            });

    assertThat(calls.get()).isZero();
    assertThat(usage.recent(10)).isEmpty();
    verifyNoInteractions(breaker);
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  void runCutsCallsWhenCourseInScopeHasNoAi(CourseAiMode mode) {
    when(modes.modeOf(COURSE_ID)).thenReturn(mode);
    var calls = new AtomicInteger();
    var executor = executor(true);
    var spec =
        spec(
            ModelFunction.EVALUATOR,
            AiCallAttribution.NONE,
            () -> {
              calls.incrementAndGet();
              return "ok";
            },
            ignored -> {});

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, COURSE_ID, null),
        () -> {
          assertThatThrownBy(() -> executor.run(spec))
              .isInstanceOf(CourseAiDisabledException.class)
              .satisfies(
                  e -> {
                    var ex = (CourseAiDisabledException) e;
                    assertThat(ex.courseCohortId()).isEqualTo(COURSE_ID);
                    assertThat(ex.domain()).isEqualTo(AiCallDomain.RAG);
                    assertThat(ex.getMessage()).isEqualTo("AI disabled for course");
                  });
          return null;
        });

    assertThat(calls.get()).isZero();
    assertThat(usage.recent(10)).isEmpty();
    verifyNoInteractions(breaker);
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  void runTutorCutsCallsWhenCourseInScopeHasNoAi(CourseAiMode mode) {
    when(modes.modeOf(COURSE_ID)).thenReturn(mode);
    var calls = new AtomicInteger();
    var executor = executor(true);
    var spec =
        spec(
            ModelFunction.TUTOR,
            AiCallAttribution.NONE,
            () -> {
              calls.incrementAndGet();
              return "ok";
            },
            ignored -> {});

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.TUTOR, COURSE_ID, null),
        () -> {
          assertThatThrownBy(() -> executor.runTutor(spec, obs -> {}))
              .isInstanceOf(CourseAiDisabledException.class)
              .satisfies(
                  e -> {
                    var ex = (CourseAiDisabledException) e;
                    assertThat(ex.courseCohortId()).isEqualTo(COURSE_ID);
                    assertThat(ex.domain()).isEqualTo(AiCallDomain.TUTOR);
                    assertThat(ex.getMessage()).isEqualTo("AI disabled for course");
                  });
          return null;
        });

    assertThat(calls.get()).isZero();
    assertThat(usage.recent(10)).isEmpty();
    verifyNoInteractions(breaker);
  }

  @Test
  void runAndRunTutorPassWithAiEnabledCourse() {
    when(modes.modeOf(COURSE_ID)).thenReturn(CourseAiMode.AI_ENABLED);
    var executor = executor(true);

    var callsRun = new AtomicInteger();
    var specRun =
        spec(
            ModelFunction.EVALUATOR,
            new AiCallAttribution(AiCallDomain.GENERATOR, COURSE_ID, null),
            () -> {
              callsRun.incrementAndGet();
              return "run-ok";
            },
            ignored -> {});
    var resultRun = executor.run(specRun);
    assertThat(resultRun).isEqualTo("run-ok");
    assertThat(callsRun.get()).isEqualTo(1);

    var callsTutor = new AtomicInteger();
    var specTutor =
        spec(
            ModelFunction.TUTOR,
            new AiCallAttribution(AiCallDomain.TUTOR, COURSE_ID, null),
            () -> {
              callsTutor.incrementAndGet();
              return "tutor-ok";
            },
            ignored -> {});
    var resultTutor = executor.runTutor(specTutor, obs -> {});
    assertThat(resultTutor).isEqualTo("tutor-ok");
    assertThat(callsTutor.get()).isEqualTo(1);

    assertThat(usage.recent(10)).hasSize(2);
  }

  @Test
  void runAndRunTutorPassWithoutCourse() {
    var executor = executor(true);

    var callsRun = new AtomicInteger();
    var specRun =
        spec(
            ModelFunction.EVALUATOR,
            AiCallAttribution.NONE,
            () -> {
              callsRun.incrementAndGet();
              return "run-no-course";
            },
            ignored -> {});
    var resultRun = executor.run(specRun);
    assertThat(resultRun).isEqualTo("run-no-course");
    assertThat(callsRun.get()).isEqualTo(1);

    var callsTutor = new AtomicInteger();
    var specTutor =
        spec(
            ModelFunction.TUTOR,
            AiCallAttribution.NONE,
            () -> {
              callsTutor.incrementAndGet();
              return "tutor-no-course";
            },
            ignored -> {});
    var resultTutor = executor.runTutor(specTutor, obs -> {});
    assertThat(resultTutor).isEqualTo("tutor-no-course");
    assertThat(callsTutor.get()).isEqualTo(1);

    verifyNoInteractions(modes);
  }

  @ParameterizedTest
  @EnumSource(
      value = CourseAiMode.class,
      names = {"NO_AI", "UNKNOWN"})
  void runAndRunTutorPassWhenEnforceIsFalse(CourseAiMode mode) {
    when(modes.modeOf(COURSE_ID)).thenReturn(mode);
    var executor = executor(false);

    var callsRun = new AtomicInteger();
    var specRun =
        spec(
            ModelFunction.EVALUATOR,
            new AiCallAttribution(AiCallDomain.GENERATOR, COURSE_ID, null),
            () -> {
              callsRun.incrementAndGet();
              return "run-enforce-false";
            },
            ignored -> {});
    var resultRun = executor.run(specRun);
    assertThat(resultRun).isEqualTo("run-enforce-false");
    assertThat(callsRun.get()).isEqualTo(1);

    var callsTutor = new AtomicInteger();
    var specTutor =
        spec(
            ModelFunction.TUTOR,
            new AiCallAttribution(AiCallDomain.TUTOR, COURSE_ID, null),
            () -> {
              callsTutor.incrementAndGet();
              return "tutor-enforce-false";
            },
            ignored -> {});
    var resultTutor = executor.runTutor(specTutor, obs -> {});
    assertThat(resultTutor).isEqualTo("tutor-enforce-false");
    assertThat(callsTutor.get()).isEqualTo(1);
  }

  @Test
  void runWithDeadlineToCourseWithoutAiCutsCall() {
    when(modes.modeOf(COURSE_ID)).thenReturn(CourseAiMode.NO_AI);
    var calls = new AtomicInteger();
    var executor = executor(true);
    var spec =
        spec(
            ModelFunction.EVALUATOR,
            new AiCallAttribution(AiCallDomain.GENERATOR, COURSE_ID, null),
            () -> {
              calls.incrementAndGet();
              return "ok";
            },
            ignored -> {});
    OperationDeadline deadline = () -> Duration.ofSeconds(10);

    assertThatThrownBy(() -> executor.run(spec, deadline))
        .isInstanceOf(CourseAiDisabledException.class);
    assertThat(calls.get()).isZero();
    assertThat(usage.recent(10)).isEmpty();
  }

  @Test
  void runTutorWithOperationToCourseWithoutAiCutsCall() {
    when(modes.modeOf(COURSE_ID)).thenReturn(CourseAiMode.NO_AI);
    var calls = new AtomicInteger();
    var executor = executor(true);
    var spec =
        spec(
            ModelFunction.TUTOR,
            new AiCallAttribution(AiCallDomain.TUTOR, COURSE_ID, null),
            () -> {
              calls.incrementAndGet();
              return "ok";
            },
            ignored -> {});
    var operation = executor.startTutorOperation(Duration.ofSeconds(10));

    assertThatThrownBy(() -> executor.runTutor(spec, operation, obs -> {}))
        .isInstanceOf(CourseAiDisabledException.class);
    assertThat(calls.get()).isZero();
    assertThat(usage.recent(10)).isEmpty();
  }

  @Test
  void runLetsInProcessRagEmbeddingsThroughWhenCourseHasNoAi() {
    when(modes.modeOf(COURSE_ID)).thenReturn(CourseAiMode.NO_AI);
    var executor = executor(true);
    var spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(ModelFunction.EMBEDDING, "onnx-local", "e5"),
            new GatewayExecutor.Execution<>(
                1,
                Duration.ofSeconds(1),
                new GatewayExecutor.Callbacks<String>(() -> "ok", ignored -> new int[] {1, 0}, ignored -> {})),
            new GatewayExecutor.FailurePolicy(
                "timeout", "failure", ModelTimeoutException::new, false),
            new AiCallAttribution(AiCallDomain.RAG, COURSE_ID, null));

    assertThat(executor.run(spec)).isEqualTo("ok");
  }

  @Test
  void runLetsInProcessRagEmbeddingsThroughWhenTheCourseModeIsUnknown() {
    when(modes.modeOf(COURSE_ID)).thenReturn(CourseAiMode.UNKNOWN);
    var executor = executor(true);
    var spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(ModelFunction.EMBEDDING, "onnx-local", "e5"),
            new GatewayExecutor.Execution<>(
                1,
                Duration.ofSeconds(1),
                new GatewayExecutor.Callbacks<String>(() -> "ok", ignored -> new int[] {1, 0}, ignored -> {})),
            new GatewayExecutor.FailurePolicy(
                "timeout", "failure", ModelTimeoutException::new, false),
            new AiCallAttribution(AiCallDomain.RAG, COURSE_ID, null));

    // ONNX local no gasta: la caída de Courses no bloquea el RAG.
    assertThat(executor.run(spec)).isEqualTo("ok");
  }

  @Test
  void runCutsExternalRagEmbeddingsWhenTheCourseModeIsUnknown() {
    when(modes.modeOf(COURSE_ID)).thenReturn(CourseAiMode.UNKNOWN);
    var executor = executor(true);
    var spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(ModelFunction.EMBEDDING, "gemini", "embedding-001"),
            new GatewayExecutor.Execution<>(
                1,
                Duration.ofSeconds(1),
                new GatewayExecutor.Callbacks<String>(() -> "ok", ignored -> new int[] {1, 0}, ignored -> {})),
            new GatewayExecutor.FailurePolicy(
                "timeout", "failure", ModelTimeoutException::new, false),
            new AiCallAttribution(AiCallDomain.RAG, COURSE_ID, null));

    assertThatThrownBy(() -> executor.run(spec))
        .isInstanceOf(CourseAiDisabledException.class);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDriftDetectedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationDriftProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort.DriftState;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort.Observation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort.RunContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CalibrationDriftMonitorTest {
  private static final BigDecimal DEFAULT_MEAN = new BigDecimal("5");

  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final UUID course = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final UUID evaluation = UUID.randomUUID();
  private final InMemoryDrift drift = new InMemoryDrift(new RunContext(run, course, UUID.randomUUID()));
  private final CalibrationDriftMonitor monitor = monitor(true);

  private CalibrationDriftMonitor monitor(boolean enabled) {
    return new CalibrationDriftMonitor(
        events,
        drift,
        new CalibrationDriftProperties(enabled, 20, 10, new BigDecimal("20")),
        new CalibrationVerdictProperties(DEFAULT_MEAN, 10, 20));
  }

  @Test
  void aWindowOverTheMeanLimitWithEnoughSamplesEmitsTheWarningOnce() {
    drift.window = corrected(10, 8);

    monitor.onCorrection(correction());

    ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(
        eq(KafkaTopics.LLM_EVENTS), eq(course.toString()), eq("CALIBRATION_DRIFT_DETECTED"),
        payload.capture(), eq(course));
    var event = (CalibrationDriftDetectedEvent) payload.getValue();
    assertThat(event.identity().calibrationRunId()).isEqualTo(run);
    assertThat(event.identity().courseId()).isEqualTo(course);
    assertThat(event.window().sampleCount()).isEqualTo(10);
    assertThat(event.window().windowSize()).isEqualTo(20);
    assertThat(event.score().meanFinalDistance()).isEqualByComparingTo("8");
    assertThat(event.score().maxMeanError()).isEqualByComparingTo("5");
    assertThat(event.dimensions().maxMeanDistance()).isEqualByComparingTo("20");
    assertThat(event.sampleBias()).contains("notas dudosas y apelaciones");
    assertThat(drift.state.alerted()).isTrue();
    assertThat(drift.state.emissions()).isEqualTo(1);
  }

  @Test
  void aWindowOnTheLimitDoesNotEmit() {
    drift.window = corrected(10, 5);

    monitor.onCorrection(correction());

    verifyNoInteractions(events);
    assertThat(drift.state.alerted()).isFalse();
  }

  @Test
  void aDimensionOverItsLimitEmitsEvenWithAGoodFinalScore() {
    drift.window = Collections.nCopies(10,
        new Observation(false, 80, Map.of("clarity", 50, "depth", 80), 80, Map.of("clarity", 80, "depth", 80)));

    monitor.onCorrection(correction());

    ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(any(), any(), any(), payload.capture(), any());
    var event = (CalibrationDriftDetectedEvent) payload.getValue();
    assertThat(event.dimensions().exceeded()).containsExactly("clarity");
    assertThat(event.dimensions().meanDistances().get("clarity")).isEqualByComparingTo("30");
  }

  @Test
  void upheldCorrectionsCountAsZeroDistance() {
    List<Observation> window = new ArrayList<>(corrected(5, 10));
    window.addAll(Collections.nCopies(5, new Observation(true, 70, Map.of("clarity", 70), 70, Map.of())));
    drift.window = window;

    monitor.onCorrection(correction());

    verifyNoInteractions(events);
  }

  @Test
  void fewerThanTheMinimumOfSamplesNeverEmits() {
    drift.window = corrected(9, 60);

    monitor.onCorrection(correction());

    verifyNoInteractions(events);
  }

  @Test
  void keepsTheWarningToOneEmissionPerRunWhileItStaysOverTheLimit() {
    drift.window = corrected(10, 8);

    monitor.onCorrection(correction());
    monitor.onCorrection(correction());
    drift.window = corrected(11, 9);
    monitor.onCorrection(correction());

    verify(events, times(1)).enqueueForCourse(any(), any(), any(), any(), any());
    assertThat(drift.state.emissions()).isEqualTo(1);
  }

  @Test
  void warnsAgainAfterTheDistanceDroppedAndWentUpAgain() {
    drift.window = corrected(10, 8);
    monitor.onCorrection(correction());
    drift.window = corrected(10, 2);
    monitor.onCorrection(correction());
    assertThat(drift.state.alerted()).isFalse();
    drift.window = corrected(10, 9);
    monitor.onCorrection(correction());

    verify(events, times(2)).enqueueForCourse(any(), any(), any(), any(), any());
    assertThat(drift.state.alerted()).isTrue();
    assertThat(drift.state.emissions()).isEqualTo(2);
  }

  @Test
  void anEvaluationWithoutACalibrationRunIsNotMeasured() {
    drift.run = null;

    monitor.onCorrection(correction());

    verifyNoInteractions(events);
    assertThat(drift.lockCalls).isZero();
  }

  @Test
  void whenDisabledItDoesNotMeasure() {
    drift.window = corrected(10, 60);

    monitor(false).onCorrection(correction());

    verify(events, never()).enqueueForCourse(any(), any(), any(), any(), any());
    assertThat(drift.lockCalls).isZero();
  }

  @Test
  void itAsksTheWindowOfTheCorrectionCourseAndSize() {
    drift.window = corrected(10, 8);

    monitor.onCorrection(correction());

    assertThat(drift.askedCourse).isEqualTo(course);
    assertThat(drift.askedLimit).isEqualTo(20);
  }

  private List<Observation> corrected(int count, int distance) {
    return Collections.nCopies(count,
        new Observation(false, 80, Map.of("clarity", 80), 80 - distance, Map.of("clarity", 80 - distance)));
  }

  private EvaluationCorrection correction() {
    return new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(evaluation, UUID.randomUUID(), course, UUID.randomUUID()),
        new EvaluationCorrection.Decision(
            null, UUID.randomUUID(), CorrectionOrigin.LOW_CONFIDENCE, CorrectionOutcome.CORRECTED, "motivo"),
        new ScoreSnapshot(80, Map.of("clarity", 80)),
        new ScoreSnapshot(70, Map.of("clarity", 70)),
        null);
  }

  /** Persistencia en memoria: el estado se conserva entre correcciones, como en la tabla. */
  private final class InMemoryDrift implements CalibrationDriftPort {
    private RunContext run;
    private DriftState state = new DriftState(false, 0);
    private List<Observation> window = List.of();
    private int lockCalls;
    private UUID askedCourse;
    private int askedLimit;

    InMemoryDrift(RunContext run) {
      this.run = run;
    }

    @Override
    public Optional<RunContext> runOf(UUID evaluationId) {
      assertThat(evaluationId).isEqualTo(evaluation);
      return Optional.ofNullable(run);
    }

    @Override
    public DriftState lockState(RunContext context) {
      lockCalls++;
      return state;
    }

    @Override
    public List<Observation> recent(UUID runId, UUID courseId, int limit) {
      askedCourse = courseId;
      askedLimit = limit;
      return window;
    }

    @Override
    public void save(UUID runId, DriftState newState, int sampleCount) {
      state = newState;
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Failure;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Result;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CalibrationResultPublisherTest {

  private final CalibrationRunExecutionPort runs = mock(CalibrationRunExecutionPort.class);
  private final CalibrationResultEventPort events = mock(CalibrationResultEventPort.class);
  private final CalibrationResultPublisher publisher =
      new CalibrationResultPublisher(runs, events, new CorrelationFactory());

  @Test
  void closesTheRunAndPublishesTheOutcomeForACourseRun() {
    UUID runId = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    var metrics = new CalibrationMetrics.Result(new BigDecimal("2.4"), 3, true);

    publisher.completeAndPublish(runId, course, metrics, Map.of("clarity", BigDecimal.ONE));

    verify(runs).finish(runId, true, new BigDecimal("2.4"), 3);
    ArgumentCaptor<Result> captor = ArgumentCaptor.forClass(Result.class);
    verify(events).publish(captor.capture(), any());
    assertThat(captor.getValue().courseId()).isEqualTo(course);
    assertThat(captor.getValue().passed()).isTrue();
    assertThat(captor.getValue().eventId())
        .isEqualTo(CalibrationResultEventPort.eventId(runId, CalibrationResultEventPort.APPROVED));
  }

  @Test
  void closesPlatformRunsWithoutPublishing() {
    UUID runId = UUID.randomUUID();
    var metrics = new CalibrationMetrics.Result(new BigDecimal("9.0"), 12, false);

    publisher.completeAndPublish(runId, null, metrics, Map.of());

    verify(runs).finish(runId, false, new BigDecimal("9.0"), 12);
    verify(events, never()).publish(any(), any());
  }

  @Test
  void failsTheRunAndPublishesTheTechnicalFailureForACourseRun() {
    UUID runId = UUID.randomUUID();
    UUID course = UUID.randomUUID();

    publisher.failAndPublish(runId, course, "PROVIDER_RATE_LIMIT", "El proveedor limitó.");

    verify(runs).fail(runId, "PROVIDER_RATE_LIMIT", "El proveedor limitó.");
    ArgumentCaptor<Failure> captor = ArgumentCaptor.forClass(Failure.class);
    verify(events).publishFailure(captor.capture(), any());
    assertThat(captor.getValue().courseId()).isEqualTo(course);
    assertThat(captor.getValue().runId()).isEqualTo(runId);
    assertThat(captor.getValue().reason()).isEqualTo("PROVIDER_RATE_LIMIT");
    assertThat(captor.getValue().eventId())
        .isEqualTo(CalibrationResultEventPort.eventId(runId, CalibrationResultEventPort.RUN_FAILED));
  }

  @Test
  void failsARunWithoutCourseWithoutPublishing() {
    UUID runId = UUID.randomUUID();

    publisher.failAndPublish(runId, null, "CALIBRATION_EXECUTION_FAILED", "Falló.");

    verify(runs).fail(runId, "CALIBRATION_EXECUTION_FAILED", "Falló.");
    verify(events, never()).publishFailure(any(), any());
  }
}

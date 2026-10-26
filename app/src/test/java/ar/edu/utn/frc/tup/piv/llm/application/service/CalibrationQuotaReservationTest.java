package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunFailurePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.ReservationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationQuotaReservationTest {
  @Test
  void consumedReservationPreventsASecondProviderExecution() {
    var budget = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.class);
    var runs = mock(CalibrationRunFailurePort.class);
    var reservationService = new CalibrationQuotaReservation(budget, runs);
    UUID runId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    UUID reservationId = UUID.randomUUID();
    when(budget.reserve(any(ReservationRequest.class))).thenReturn(new BudgetReservation(reservationId,
        ModelFunction.EVALUATOR, LocalDate.now(), null, runId, cohortId, BudgetReservation.Status.CONSUMED,
        1, 1000L, 0.01, Instant.now(), null));

    var attempt = reservationService.reserve(runId, cohortId, 1);

    assertThat(attempt.proceed()).isFalse();
    assertThat(attempt.reservationId()).isEqualTo(reservationId);
    verify(budget).reserve(any(ReservationRequest.class));
    verify(runs, never()).fail(any(), any(), any());
  }

  @Test
  void aRejectedReservationFailsTheRunThroughThePublisherWithItsCourse() {
    var budget = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.class);
    var runs = mock(CalibrationRunFailurePort.class);
    var publisher = mock(CalibrationResultPublisher.class);
    var reservationService = new CalibrationQuotaReservation(budget, runs, publisher);
    UUID runId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    when(budget.reserve(any(ReservationRequest.class)))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException(ModelFunction.EVALUATOR, "sin cuota"));

    var attempt = reservationService.reserve(runId, cohortId, 1);

    assertThat(attempt.proceed()).isFalse();
    verify(publisher).failAndPublish(
        org.mockito.ArgumentMatchers.eq(runId), org.mockito.ArgumentMatchers.eq(cohortId),
        org.mockito.ArgumentMatchers.eq("QUOTA_EXCEEDED"), any());
    verify(runs, never()).fail(any(), any(), any());
    verify(runs).refreshStability(runId);
  }
}

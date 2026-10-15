package ar.edu.utn.frc.tup.piv.llm.domain.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BudgetReservationTest {

  @Test
  void createsReservationWithCohortSubjectAndNullOwner() {
    UUID resId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    Instant now = Instant.now();
    LocalDate today = LocalDate.now();

    BudgetReservation reservation = new BudgetReservation(
        resId,
        ModelFunction.EVALUATOR,
        today,
        null,
        null,
        cohortId,
        BudgetReservation.Status.HELD,
        1,
        1500L,
        0.05,
        now,
        now.plusSeconds(300));

    assertThat(reservation.reservationId()).isEqualTo(resId);
    assertThat(reservation.function()).isEqualTo(ModelFunction.EVALUATOR);
    assertThat(reservation.periodStart()).isEqualTo(today);
    assertThat(reservation.ownerUserId()).isNull();
    assertThat(reservation.calibrationRunId()).isNull();
    assertThat(reservation.courseCohortId()).isEqualTo(cohortId);
    assertThat(reservation.status()).isEqualTo(BudgetReservation.Status.HELD);
    assertThat(reservation.reservedCalls()).isEqualTo(1);
    assertThat(reservation.reservedTokens()).isEqualTo(1500L);
    assertThat(reservation.reservedCostUsd()).isEqualTo(0.05);
    assertThat(reservation.heldAt()).isEqualTo(now);
    assertThat(reservation.leaseUntil()).isEqualTo(now.plusSeconds(300));
  }

  @Test
  void createsReservationWithOwnerUserWhenPresent() {
    UUID resId = UUID.randomUUID();
    UUID ownerId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();
    Instant now = Instant.now();
    LocalDate today = LocalDate.now();

    BudgetReservation reservation = new BudgetReservation(
        resId,
        ModelFunction.TUTOR,
        today,
        ownerId,
        runId,
        cohortId,
        BudgetReservation.Status.CONSUMED,
        2,
        3000L,
        0.10,
        now,
        null);

    assertThat(reservation.ownerUserId()).isEqualTo(ownerId);
    assertThat(reservation.calibrationRunId()).isEqualTo(runId);
    assertThat(reservation.status()).isEqualTo(BudgetReservation.Status.CONSUMED);
  }

  @Test
  void verifiesAllStatusesExist() {
    assertThat(BudgetReservation.Status.values()).containsExactly(
        BudgetReservation.Status.HELD,
        BudgetReservation.Status.CONSUMED,
        BudgetReservation.Status.RELEASED,
        BudgetReservation.Status.EXPIRED);
  }
}

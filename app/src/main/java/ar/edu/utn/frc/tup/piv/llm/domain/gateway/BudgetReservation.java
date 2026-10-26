package ar.edu.utn.frc.tup.piv.llm.domain.gateway;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record BudgetReservation(
    UUID reservationId,
    ModelFunction function,
    LocalDate periodStart,
    UUID ownerUserId,
    UUID calibrationRunId,
    UUID courseCohortId,
    Status status,
    int reservedCalls,
    long reservedTokens,
    double reservedCostUsd,
    Instant heldAt,
    Instant leaseUntil) {

  /** Estados persistidos de un hold de cuota. */
  public enum Status { HELD, CONSUMED, RELEASED, EXPIRED }
}

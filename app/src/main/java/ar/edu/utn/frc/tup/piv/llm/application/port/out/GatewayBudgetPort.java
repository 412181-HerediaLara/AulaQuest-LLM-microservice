package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto transaccional de reserva y conciliación de cuota agregada. */
public interface GatewayBudgetPort {
  /** @return versionado de políticas, más reciente primero. */
  List<BudgetPolicyVersion> listPolicies();

  /** @param function función administrada
   * @return límites de la política vigente */
  Optional<BudgetPolicyLimits> currentLimits(ModelFunction function);

  /** Persiste la siguiente versión de política y devuelve la versión vigente.
   * @param change datos y auditoría del cambio
   * @return versión guardada */
  BudgetPolicyVersion savePolicy(BudgetPolicyChange change);

  /** Reserva cuota de forma atómica para una corrida.
   * @param request parámetros de la reserva.
   * @return hold persistido.
   * @throws RuntimeException si falta la política o se excede la cuota. */
  BudgetReservation reserve(ReservationRequest request);

  /** Libera un hold; repetir la operación no cambia el resultado.
   * @param reservationId identificador del hold.
   * @return reserva actualizada, si existe. */
  Optional<BudgetReservation> release(UUID reservationId);

  /** Concilia uso real y consume el hold; repetirla no duplica uso.
   * @param reservationId identificador del hold.
   * @param usage consumo informado por el gateway.
   * @return reserva actualizada, si existe. */
  Optional<BudgetReservation> consume(UUID reservationId, Usage usage);

  /** Reconcilia y marca como EXPIRED los holds cuyo lease venció.
   * @return cantidad de reservas expiradas conciliadas. */
  int expireHeldReservations();

  record ReservationRequest(
      ModelFunction function,
      UUID ownerUserId,
      UUID calibrationRunId,
      UUID courseCohortId,
      int calls,
      long tokens,
      double costUsd,
      Instant leaseUntil,
      String requestId,
      String traceparent) {
  }

  /** Uso real informado por el gateway.
   * @param calls llamadas consumidas.
   * @param tokens tokens consumidos.
   * @param costUsd costo consumido. */
  record Usage(int calls, long tokens, double costUsd) { }

  record BudgetPolicyLimits(long maxCalls, long maxTokens, BigDecimal maxCostUsd) { }

  record BudgetPolicyDates(Instant effectiveFrom, Instant effectiveTo) { }

  record BudgetPolicyAudit(UUID changedByUserId, String reason) { }

  record BudgetPolicyVersion(UUID policyId, String functionKey, String periodKind,
      BudgetPolicyLimits limits, BudgetPolicyDates dates, BudgetPolicyAudit audit) { }

  record BudgetPolicyChangeAudit(UUID actor, String reason) { }

  record BudgetPolicyTrace(String requestId, String traceparent) { }

  record BudgetPolicyChange(String functionKey, BudgetPolicyLimits limits,
      BudgetPolicyChangeAudit audit, BudgetPolicyTrace trace) { }
}

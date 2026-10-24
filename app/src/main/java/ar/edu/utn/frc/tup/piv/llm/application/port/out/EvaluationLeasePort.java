package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** Claims de evaluación sobre la cola existente; no crea otra autoridad económica. */
public interface EvaluationLeasePort {
  /** @param attempt intento académico
   * @param lease vigencia del propietario
   * @return token si esta ejecución creó el claim inicial */
  Optional<UUID> claimInitial(ClosedAttempt attempt, Duration lease);

  /** Bloquea y verifica el propietario solo durante una fase de persistencia.
   * @param attemptId intento
   * @param leaseId propietario
   * @return si conserva un lease no vencido */
  boolean lockLease(UUID attemptId, UUID leaseId);

  /** @param attemptId intento
   * @return si su procesamiento terminó */
  boolean completed(UUID attemptId);
}

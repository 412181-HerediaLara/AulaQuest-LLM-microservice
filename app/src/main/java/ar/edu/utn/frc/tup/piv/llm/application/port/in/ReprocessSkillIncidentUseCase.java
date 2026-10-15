package ar.edu.utn.frc.tup.piv.llm.application.port.in;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.ReprocessingStatus;
import java.util.UUID;

/** Caso de uso del reproceso seguro de una evaluación afectada por un incidente
 * de skill ya resuelto (D-132, Fase 5). Es el punto de disparo de F5-03: lo
 * invocará el listener de incidentes de skill y, eventualmente, el endpoint
 * {@code POST /api/llm/v1/evaluator-incidents/{incidentId}/reprocess}. No crea
 * rutas HTTP por sí mismo. */
public interface ReprocessSkillIncidentUseCase {

  /** Registra y despacha una subcorrida nueva y segura para un intento afectado.
   * Nunca muta la evaluación histórica ni invoca una versión de skill no
   * disponible; un replay con la misma clave de idempotencia es un no-op.
   * @param command datos del reproceso
   * @return la subcorrida creada o la ya existente para esa clave */
  ReprocessingResult reprocess(ReprocessSkillIncidentCommand command);

  record ReprocessSkillIncidentCommand(
      UUID incidentId,
      UUID originSkillVersionId,
      UUID targetSkillVersionId,
      UUID targetAttemptId,
      String reason,
      String idempotencyKey,
      String requestId,
      String traceparent) { }

  /** Resultado de la orquestación del reproceso.
   * @param reprocessingRunId id de la subcorrida
   * @param idempotencyKey clave de idempotencia aplicada
   * @param status estado de la subcorrida tras la invocación
   * @param created {@code true} si esta invocación creó la subcorrida;
   *     {@code false} si un replay devolvió una existente */
  record ReprocessingResult(
      UUID reprocessingRunId, String idempotencyKey, ReprocessingStatus status, boolean created) { }
}

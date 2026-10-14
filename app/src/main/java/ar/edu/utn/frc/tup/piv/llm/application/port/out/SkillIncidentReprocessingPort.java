package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Puerto de persistencia del reproceso durable de una evaluación afectada por
 * un incidente de skill (D-132). Separa el servicio de aplicación del esquema
 * JDBC para poder probar la orquestación sin base de datos. */
@SuppressWarnings("PMD.CommentSize")
public interface SkillIncidentReprocessingPort {

  /** Busca el incidente de skill a reprocesar.
   * @param incidentId incidente de origen
   * @return estado y motivo ciego del incidente, si existe */
  Optional<IncidentSnapshot> findIncident(UUID incidentId);

  /** Busca el estado de una versión de skill.
   * @param skillVersionId versión a consultar
   * @return estado de la versión, si existe */
  Optional<SkillVersionSnapshot> findSkillVersion(UUID skillVersionId);

  /** Lee la obligación evaluada y su snapshot de perfil inmutable ya enlazado.
   * Nunca devuelve la transcripción cruda: sólo su hash, para no exponer
   * contenido del alumno en el snapshot seguro.
   * @param attemptId intento afectado
   * @return partición, snapshot enlazado y hash de la transcripción, si existe */
  Optional<AttemptSnapshot> findAttempt(UUID attemptId);

  /** Registra la subcorrida PENDING de forma idempotente por
   * {@code idempotency_key}: un replay no inserta una segunda fila.
   * @param run datos de la subcorrida a registrar
   * @return la subcorrida insertada, o vacío si la clave ya existía */
  Optional<ReprocessingRun> insertPending(PendingReprocessingRun run);

  /** Busca una subcorrida por su clave de idempotencia.
   * @param idempotencyKey clave determinista del reproceso
   * @return la subcorrida registrada, si existe */
  Optional<ReprocessingRun> findByIdempotencyKey(String idempotencyKey);

  /** Serializes creation attempts for one incident in the current transaction.
   * @param incidentId incident being reprocessed */
  void lockIncident(UUID incidentId);

  /** Checks whether the incident already has an unfinished run.
   * @param incidentId incident being reprocessed
   * @return true while a run is pending or running */
  boolean hasOpenRun(UUID incidentId);

  /** Reclama para reintento una subcorrida fallida, conservando su identidad.
   * @param idempotencyKey clave de idempotencia
   * @return la corrida reabierta sólo si seguía FAILED */
  Optional<ReprocessingRun> retryFailed(String idempotencyKey);

  /** Marca la subcorrida como {@code RUNNING}.
   * @param reprocessingRunId subcorrida a marcar */
  void markRunning(UUID reprocessingRunId);

  /** Deja la subcorrida esperando el reenvío del origen.
   * @param reprocessingRunId subcorrida a pausar */
  void markAwaitingOriginResend(UUID reprocessingRunId);

  /** Marca la subcorrida como {@code COMPLETED}.
   * @param reprocessingRunId subcorrida a cerrar */
  void markCompleted(UUID reprocessingRunId);

  /** Marca la subcorrida como {@code FAILED} con un motivo ciego acotado.
   * @param reprocessingRunId subcorrida a marcar
   * @param failureReason motivo ciego del fallo */
  void markFailed(UUID reprocessingRunId, String failureReason);

  /** Dispara la nueva subcorrida reencolando la obligación con una época nueva,
   * sin pisar el snapshot ni el contador de reintentos históricos.
   * @param attemptId intento a reencolar
   * @param originIncidentId incidente que originó el reproceso
   * @param reason motivo auditado del reproceso
   * @param idempotencyKey clave idempotente de la solicitud
   * @param requestId identificador de solicitud para trazabilidad
   * @param traceparent contexto W3C recibido con la solicitud
   * @return {@code true} si se actualizó exactamente una fila */
  boolean reenqueueAttempt(
      UUID attemptId,
      UUID originIncidentId,
      String reason,
      String idempotencyKey,
      String requestId,
      String traceparent);

  /** Estado y motivo ciego de un incidente.
   * @param status {@code OPEN} o {@code RESOLVED}
   * @param reasonCode código ciego del motivo de apertura */
  record IncidentSnapshot(String status, String reasonCode) { }

  /** Estado de una versión de skill.
   * @param state estado del ciclo de vida (ver {@code SkillState}) */
  record SkillVersionSnapshot(String state) { }

  /** Obligación evaluada y su snapshot inmutable ya enlazado.
   * @param courseCohortId partición curso/cohorte
   * @param profileSnapshotId snapshot de perfil enlazado, si lo hay
   * @param profileContent JSON canónico del snapshot enlazado, si lo hay
   * @param transcriptHash SHA-256 hex de la transcripción, nunca su contenido
   * @param state estado actual de la obligación diferida */
  record AttemptSnapshot(
      UUID courseCohortId,
      UUID profileSnapshotId,
      String profileContent,
      String transcriptHash,
      String state) { }

  /** Fila PENDING a registrar.
   * @param originIncidentId incidente de origen
   * @param originSkillVersionId versión de skill insegura que originó el incidente
   * @param targetSkillVersionId versión segura a invocar, puede ser nula
   * @param targetAttemptId intento afectado a reprocesar
   * @param courseCohortId partición curso/cohorte
   * @param idempotencyKey clave determinista del reproceso
   * @param profileSnapshotId snapshot inmutable reutilizado, si lo hay
   * @param snapshotContent JSON del snapshot seguro de la evaluación previa
   * @param requestId id de correlación propagado
   * @param traceparent contexto de traza W3C propagado */
  record PendingReprocessingRun(
      UUID originIncidentId,
      UUID originSkillVersionId,
      UUID targetSkillVersionId,
      UUID targetAttemptId,
      UUID courseCohortId,
      String idempotencyKey,
      UUID profileSnapshotId,
      String snapshotContent,
      String requestId,
      String traceparent) { }

  /** Subcorrida registrada, vista mínima para responder un replay.
   * @param reprocessingRunId id de la subcorrida
   * @param status estado actual de la subcorrida */
  record ReprocessingRun(UUID reprocessingRunId, String status) { }
}

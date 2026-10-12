package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.Instant;
import java.util.UUID;

/** Una fila del registro de activaciones (MOD-H10a): la activa es la última.
 * @param seq orden de registro, 0 antes de guardarse
 * @param change qué versión pasa a regir y cómo
 * @param provenance ADMIN y motivos
 * @param idempotencyKey clave del pedido, o null
 * @param createdAt cuándo se registró, null antes de guardarse */
public record PolicyActivation(
    long seq, Change change, Provenance provenance, String idempotencyKey, Instant createdAt) {

  /** Cómo pasó a regir la versión. */
  public enum Action { ACTIVATE, ROLLBACK }

  /** @param policyVersion versión que pasa a regir
   * @param previousVersion versión que regía, null en la primera
   * @param action activación o vuelta atrás */
  public record Change(int policyVersion, Integer previousVersion, Action action) {
  }

  /** @param actor ADMIN que lo pidió
   * @param reason motivo
   * @param exceptionReason motivo de la excepción si el examen no alcanzó */
  public record Provenance(UUID actor, String reason, String exceptionReason) {
  }
}

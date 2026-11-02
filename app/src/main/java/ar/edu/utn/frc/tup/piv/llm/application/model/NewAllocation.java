package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

// Asignacion a guardar: el monto total de un alumno en un curso, no un
// incremento. Quien asigna sale del actor, que además lleva el request id
// y el traceparent reales del pedido para el journal de procedencia.
/** @param courseCohortId curso-cohorte
 * @param studentId alumno
 * @param allocatedUsd total asignado al alumno, con 4 decimales
 * @param reason motivo, o {@code null}
 * @param idempotencyKey clave del pedido
 * @param actor identidad y correlación del pedido, con usuario delegado */
public record NewAllocation(
    UUID courseCohortId,
    UUID studentId,
    BigDecimal allocatedUsd,
    String reason,
    UUID idempotencyKey,
    CallerIdentity actor) {

  /** La procedencia nunca se registra con una correlación inventada. */
  public NewAllocation {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(actor.delegatedUserId(), "actor.delegatedUserId");
  }

  /** @return quien asigna: el usuario delegado del actor */
  public UUID createdBy() {
    return actor.delegatedUserId();
  }
}

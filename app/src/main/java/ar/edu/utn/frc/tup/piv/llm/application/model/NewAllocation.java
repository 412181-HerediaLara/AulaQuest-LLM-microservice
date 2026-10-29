package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.UUID;

// Asignacion a guardar: el monto total de un alumno en un curso, no un
// incremento.
/** @param courseCohortId curso-cohorte
 * @param studentId alumno
 * @param allocatedUsd total asignado al alumno, con 4 decimales
 * @param reason motivo, o {@code null}
 * @param idempotencyKey clave del pedido
 * @param createdBy quien asigna */
public record NewAllocation(
    UUID courseCohortId,
    UUID studentId,
    BigDecimal allocatedUsd,
    String reason,
    UUID idempotencyKey,
    UUID createdBy) { }

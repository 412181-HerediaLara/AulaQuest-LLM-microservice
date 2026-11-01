package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.UUID;

// Asignacion a guardar: el monto total de un alumno en un curso, no un
// incremento.

public record NewAllocation(
    UUID courseCohortId,
    UUID studentId,
    BigDecimal allocatedUsd,
    String reason,
    UUID idempotencyKey,
    UUID createdBy,
    CallerIdentity actor) {

}

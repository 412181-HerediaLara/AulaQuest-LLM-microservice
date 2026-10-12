package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;
import java.util.UUID;

// Pedido de reparto tal como llega, sin validar el monto.
/** @param courseCohortId curso-cohorte
 * @param studentIds alumnos que reciben el mismo monto
 * @param amountUsd monto total asignado a cada uno, cadena decimal
 * @param reason motivo opcional
 * @param idempotencyKey clave de idempotencia del pedido
 * @param actor docente que asigna */
public record AssignAllocation(
    UUID courseCohortId,
    List<UUID> studentIds,
    String amountUsd,
    String reason,
    UUID idempotencyKey,
    CallerIdentity actor) { }

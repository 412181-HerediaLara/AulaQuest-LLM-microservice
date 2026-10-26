package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import java.time.Instant;

/** Fechas de una operación, para la respuesta; las fija la base.
 * @param createdAt aceptación
 * @param dispatchedAt despacho al proveedor, o {@code null}
 * @param completedAt estado terminal, o {@code null}
 * @param outputPurgedAt purga de la salida por retención, o {@code null} */
public record InferenceTimeline(Instant createdAt, Instant dispatchedAt, Instant completedAt,
    Instant outputPurgedAt) { }

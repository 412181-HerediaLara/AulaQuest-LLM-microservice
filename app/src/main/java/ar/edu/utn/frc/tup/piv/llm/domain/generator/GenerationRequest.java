package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.time.Instant;
import java.util.UUID;

// Pedido de generación guardado, con su estado actual y su traza.
public record GenerationRequest(
    UUID id,
    UUID courseCohortId,
    UUID requestedBy,
    GenerationSpec spec,
    State state,
    Trace trace) {

  // Estado del pedido: intentos, último fallo y fechas (nulas si no hay).
  public record State(
      GenerationStatus status,
      int attempts,
      Failure failure,
      Instant createdAt,
      Instant startedAt,
      Instant finishedAt) { }

  /**
   * Motivo de un fallo, apto para mostrar al docente.
   *
   * @param code código corto y estable
   * @param detail explicación sin datos internos
   */
  public record Failure(String code, String detail) { }

  /**
   * Identificadores de correlación del pedido original.
   *
   * @param requestId identificador de pedido, null si no llegó
   * @param traceparent traza W3C, null si no llegó
   */
  public record Trace(String requestId, String traceparent) { }
}

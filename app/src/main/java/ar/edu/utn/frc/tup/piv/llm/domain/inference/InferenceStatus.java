package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** Estado de ejecución de una operación de inferencia. COMPLETED es
 * generación terminada y válida, no corrección aceptada (eso es del llamador). */
public enum InferenceStatus {
  /** Aceptada y guardada; todavía no se despachó. */
  ACCEPTED,
  /** Aceptada, esperando presupuesto o el modo del curso; no es terminal. */
  WAITING,
  /** Enviada al proveedor; se guarda antes de enviarla. */
  DISPATCHED,
  /** Salida válida contra el esquema. */
  COMPLETED,
  /** Terminó sin salida válida, con su motivo. */
  FAILED,
  /** Cancelada antes de despacharse, sin gasto. */
  CANCELLED,
  /** Se despachó y no se sabe qué pasó; se reconcilia, nunca se redespacha. */
  OUTCOME_UNKNOWN;

  /** @return si la operación ya no cambia de estado */
  public boolean terminal() {
    return this == COMPLETED || this == FAILED || this == CANCELLED;
  }
}

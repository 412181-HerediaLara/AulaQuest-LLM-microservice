package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

/**
 * Qué hizo un turno. Solo {@link #MESSAGE} llama al modelo por un mensaje del
 * docente y consume el límite de turnos de la sesión.
 */
public enum CopilotTurnKind {
  /** Mensaje del docente que el modelo responde. */
  MESSAGE,
  /** Edición directa del docente, sin modelo. */
  MANUAL_EDIT,
  /** Generación de casos por puntaje objetivo. */
  GENERATE_CASES,
  /** Ensayo de casos contra el puntaje de referencia. */
  REHEARSE,
  /** Cambio de etapa. */
  STAGE_CHANGE;

  /** @return {@code true} si el turno cuenta para el límite de mensajes con modelo */
  public boolean consumesMessageLimit() {
    return this == MESSAGE;
  }
}

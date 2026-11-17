package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

// Cómo terminó un turno de chat: aplicado, sin trabajo (SKIPPED) o fallido con
// su código. La tarea lo traduce al resultado JSON y cierra el turno.
/**
 * @param skipped si no había nada que hacer
 * @param errorCode código de falla, o nulo si se aplicó o se salteó
 */
record CopilotTurnOutcome(boolean skipped, String errorCode) {

  /** Turno aplicado. */
  static final CopilotTurnOutcome APPLIED = new CopilotTurnOutcome(false, null);
  /** Turno sin trabajo. */
  static final CopilotTurnOutcome SKIPPED = new CopilotTurnOutcome(true, null);

  /**
   * @param code código de falla
   * @return resultado fallido
   */
  static CopilotTurnOutcome failed(String code) {
    return new CopilotTurnOutcome(false, code);
  }
}

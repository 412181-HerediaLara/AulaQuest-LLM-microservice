package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

/** Estado de un turno. Un turno del docente que todavía no terminó está en curso. */
public enum CopilotTurnStatus {
  /** Encolado, sin tomar por el worker. */
  PENDING,
  /** Tomado por el worker. */
  RUNNING,
  /** Terminó y su resultado se aplicó (o no tenía nada que aplicar). */
  SUCCEEDED,
  /** Terminó sin resultado; lleva un código de error. */
  FAILED;

  /** @return {@code true} si el turno todavía no terminó (PENDING o RUNNING) */
  public boolean isInFlight() {
    return this == PENDING || this == RUNNING;
  }
}

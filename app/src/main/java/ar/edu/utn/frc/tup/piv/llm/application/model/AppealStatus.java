package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Estado derivado de una apelación: nada se actualiza, lo marca su corrección. */
public enum AppealStatus {
  /** Sin corrección que la resuelva. */
  OPEN,
  /** Resuelta con una corrección de la nota. */
  RESOLVED,
  /** Resuelta manteniendo la nota. */
  REJECTED;

  /** @param outcome resultado de la corrección que la resuelve, o {@code null}
   * @return el estado de la apelación */
  public static AppealStatus of(CorrectionOutcome outcome) {
    if (outcome == null) {
      return OPEN;
    }
    return outcome == CorrectionOutcome.CORRECTED ? RESOLVED : REJECTED;
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Signals that the requested calibration exceeds a certified context budget. */
public final class CalibrationBudgetExceededException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Creates the stable budget rejection. */
  public CalibrationBudgetExceededException() {
    super("CALIBRATION_BUDGET_EXCEEDED");
  }
}

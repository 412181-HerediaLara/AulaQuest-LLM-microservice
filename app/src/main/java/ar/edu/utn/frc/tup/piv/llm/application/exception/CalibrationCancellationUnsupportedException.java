package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Signals that a calibration run cannot be cancelled by a teacher. */
public final class CalibrationCancellationUnsupportedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Creates the stable cancellation rejection. */
  public CalibrationCancellationUnsupportedException() {
    super("CALIBRATION_CANCELLATION_UNSUPPORTED");
  }
}

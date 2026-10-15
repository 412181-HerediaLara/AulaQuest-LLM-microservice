package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Optimistic revision conflict while editing a calibration draft. */
public final class CalibrationDraftRevisionConflictException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Constructs the conflict with its stable domain code. */
  public CalibrationDraftRevisionConflictException() {
    super("CALIBRATION_DRAFT_REVISION_CONFLICT");
  }
}

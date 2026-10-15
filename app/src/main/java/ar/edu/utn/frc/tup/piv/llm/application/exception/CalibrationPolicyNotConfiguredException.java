package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Indicates that neither a course nor a global calibration policy is effective. */
public final class CalibrationPolicyNotConfiguredException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Constructs the missing-policy domain error. */
  public CalibrationPolicyNotConfiguredException() {
    super("CALIBRATION_POLICY_NOT_CONFIGURED");
  }
}

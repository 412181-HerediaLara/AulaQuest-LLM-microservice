package ar.edu.utn.frc.tup.piv.llm.domain.requiredresource;

/** Calibration state names exposed by the required-resource projection. */
public enum RequiredResourceState {
  /** Usable calibration. */
  ACTIVE,
  /** Calibration running. */
  RUNNING,
  /** Calibration failed. */
  FAILED,
  /** Recalibration needed. */
  RECALIBRATION_REQUIRED,
  /** Deployment changed while inactive. */
  RECALIBRATION_REQUIRED_DEPLOYMENT_CHANGED,
  /** Security block. */
  BLOCKED_SECURITY,
  /** No calibration exists. */
  NO_CALIBRATION
}

package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

/** Lifecycle of a persisted calibration draft. */
public enum CalibrationDraftState {
  /** Draft is editable and has not started a run. */
  DRAFT,
  /** Draft was consumed to create a run. */
  CONSUMED,
  /** Draft was abandoned by its owner. */
  ABANDONED
}

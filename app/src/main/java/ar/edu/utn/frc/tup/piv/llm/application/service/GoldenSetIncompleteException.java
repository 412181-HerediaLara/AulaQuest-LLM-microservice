package ar.edu.utn.frc.tup.piv.llm.application.service;

/** Raised when a derived Golden Set still has human-reference cells missing. */
public final class GoldenSetIncompleteException extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;
  /** Number of missing cells. */
  private final long missingCells;

  /** @param cells missing reference cells */
  public GoldenSetIncompleteException(long cells) {
    super("CALIBRATION_GOLDEN_SET_INCOMPLETE");
    this.missingCells = cells;
  }

  /** @return missing reference cells */
  public long missingCount() {
    return missingCells;
  }
}

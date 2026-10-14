package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.UUID;

/** Computed calibration case result to persist.
 * @param identity case identifiers
 * @param scores human and model scores
 * @param errors computed errors */
public record CalibrationCaseResultData(Identity identity, Scores scores, Errors errors) {
  /** @param runId calibration run
   * @param caseId evaluated case */
  public record Identity(UUID runId, UUID caseId) { }

  /** @param modelScoresJson model scores as JSON
   * @param humanFinalScore human final score
   * @param modelFinalScore model final score */
  public record Scores(
      String modelScoresJson, BigDecimal humanFinalScore, BigDecimal modelFinalScore) { }

  /** @param dimensionErrorsJson per-dimension errors as JSON
   * @param finalError final error */
  public record Errors(String dimensionErrorsJson, BigDecimal finalError) { }
}

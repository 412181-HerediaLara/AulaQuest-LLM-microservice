package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.DimensionRow;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluatedAttempt;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationRow;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository.EvaluationVersions;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Arma una {@link EvaluationRow} a partir de sus columnas, en el orden de la tabla. Solo para tests. */
public final class PublishedEvaluationRows {

  private PublishedEvaluationRows() { }

  public static EvaluationRow flat(
      UUID id,
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId,
      UUID rubricVersionId,
      String rubricKind,
      String provider,
      String modelVersionId,
      String promptVersion,
      String policyVersion,
      String evaluatedContentHash,
      int score,
      Instant createdAt,
      List<DimensionRow> dimensions) {
    return new EvaluationRow(
        id,
        new EvaluatedAttempt(attemptId, courseCohortId, learnerId, evaluatedContentHash),
        new EvaluationVersions(
            rubricVersionId, rubricKind, provider, modelVersionId, promptVersion, policyVersion),
        score,
        createdAt,
        dimensions);
  }
}

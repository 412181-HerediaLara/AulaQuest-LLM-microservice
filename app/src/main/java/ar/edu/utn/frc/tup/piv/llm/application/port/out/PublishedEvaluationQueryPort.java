package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForRelease;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationOwner;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedLearnerEvaluation;
import java.util.Optional;
import java.util.UUID;

/** Reads published evaluation metadata for learner workflows. */
public interface PublishedEvaluationQueryPort {
  /** @param attemptId attempt whose published evaluation is requested
   * @return evaluation metadata when it exists */
  Optional<PublishedEvaluationAttempt> findPublishedByAttempt(UUID attemptId);

  /** @param attemptId attempt whose evaluation is to be corrected
   * @return correction baseline when the evaluation exists */
  Optional<PublishedEvaluationForCorrection> findPublishedForCorrection(UUID attemptId);

  /** @param attemptId learner attempt to read
   * @return learner-visible evaluation and explanation when published */
  Optional<PublishedLearnerEvaluation> findForLearner(UUID attemptId);

  /** @param attemptId attempt whose owner is checked before acting on it
   * @return learner and organization of the row when it exists */
  Optional<PublishedEvaluationOwner> findOwnerByAttempt(UUID attemptId);

  /** @param attemptId attempt whose held score is about to be published
   * @return the evaluation with what its score event needs, if any */
  Optional<PublishedEvaluationForRelease> findForRelease(UUID attemptId);
}

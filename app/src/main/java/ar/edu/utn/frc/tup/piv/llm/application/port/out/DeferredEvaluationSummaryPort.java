package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DeferredEvaluationSummary;
import java.util.UUID;

/** Reads aggregate status for deferred evaluations in a cohort. */
public interface DeferredEvaluationSummaryPort {
  /** @param courseCohortId cohort to summarize
   * @return current aggregate status */
  DeferredEvaluationSummary summarize(UUID courseCohortId);
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationSummaryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DeferredEvaluationSummary;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Provides an aggregate-only read model for deferred AI evaluation work. */
@Service
@Transactional(readOnly = true)
public class DeferredEvaluationSummaryService {
  /** Persistent aggregate read model. */
  private final DeferredEvaluationSummaryPort repository;

  /** @param repositoryParam deferred evaluation summary repository */
  public DeferredEvaluationSummaryService(DeferredEvaluationSummaryPort repositoryParam) {
    this.repository = Objects.requireNonNull(repositoryParam);
  }

  /** @param courseCohortId cohort to summarize
   * @return current aggregate status */
  public DeferredEvaluationSummary summarize(UUID courseCohortId) {
    Objects.requireNonNull(courseCohortId, "courseCohortId no puede ser null");
    return repository.summarize(courseCohortId);
  }
}

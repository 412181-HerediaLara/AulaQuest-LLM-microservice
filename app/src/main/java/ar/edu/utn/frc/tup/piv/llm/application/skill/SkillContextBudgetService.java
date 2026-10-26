package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContextBudget;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Context budget estimation, with final admission left to the AI Gateway. */
@Service
public final class SkillContextBudgetService {
  /** Token estimation port. */
  private final ContextBudgetEstimator estimator;
  /** Configured context limit. */
  private final long limit;
  /** @param estimatorParam token counting port
   * @param limitParam configured limit */
  public SkillContextBudgetService(ContextBudgetEstimator estimatorParam,
      @Value("${llm.context-budget.limit-tokens:8192}") long limitParam) {
    this.estimator = estimatorParam;
    this.limit = limitParam;
  }
  /** @param model model identifier
   * @param components context parts
   * @return estimate */
  public SkillContextBudget estimate(String model, Map<String, String> components) {
    return estimator.estimate(model, components, limit);
  }
}

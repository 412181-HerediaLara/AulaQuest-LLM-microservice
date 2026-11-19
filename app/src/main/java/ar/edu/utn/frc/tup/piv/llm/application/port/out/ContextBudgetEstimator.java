package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContextBudget;
import java.util.Map;
import java.util.Set;

/** Provider-neutral token counting boundary; never invokes a model provider. */
public interface ContextBudgetEstimator {
  /**
   * Estimates tokens without invoking a provider.
   * @param model model identifier
   * @param components named context components
   * @param limitTokens configured limit
   * @return deterministic estimate
   */
  SkillContextBudget estimate(String model, Map<String, String> components, long limitTokens);

  /**
   * Identifies the tokenizer this estimator actually counts with for a model.
   * @param model model identifier, or {@code null} when unknown
   * @return stable tokenizer identifier suitable for certification metadata
   */
  String tokenizerIdFor(String model);

  /**
   * Tokenizer identifiers this estimator can report, i.e. the ones a certified
   * snapshot may legitimately carry.
   * @return stable, immutable set of tokenizer identifiers
   */
  Set<String> supportedTokenizerIds();
}

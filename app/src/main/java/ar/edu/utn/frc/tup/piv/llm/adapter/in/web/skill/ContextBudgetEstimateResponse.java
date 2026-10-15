package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContextBudget;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/** @param model model identifier
 * @param estimatedTokens estimated token count
 * @param limitTokens configured limit
 * @param components component counts
 * @param exactTokenizer whether tokenizer is exact
 * @param withinLimit whether estimate fits */
public record ContextBudgetEstimateResponse(
    String model,
    @JsonProperty("estimated_tokens") long estimatedTokens,
    @JsonProperty("limit_tokens") long limitTokens,
    Map<String, Long> components,
    @JsonProperty("exact_tokenizer") boolean exactTokenizer,
    @JsonProperty("within_limit") boolean withinLimit) {
  /** Converts the domain estimate to the HTTP projection.
   * @param budget domain estimate
   * @return HTTP response */
  public static ContextBudgetEstimateResponse from(SkillContextBudget budget) {
    return new ContextBudgetEstimateResponse(budget.model(), budget.estimatedTokens(),
        budget.limitTokens(), budget.components(), budget.exactTokenizer(), budget.withinLimit());
  }
}

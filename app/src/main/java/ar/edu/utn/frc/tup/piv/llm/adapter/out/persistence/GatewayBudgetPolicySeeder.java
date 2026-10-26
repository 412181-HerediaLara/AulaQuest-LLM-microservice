package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Seeds the evaluator budget only when the database has no current policy. */
@Component
public final class GatewayBudgetPolicySeeder implements ApplicationRunner {
  /** Repository that owns policy persistence. */
  private final GatewayBudgetRepository repository;
  /** Configured default daily call cap. */
  private final long maxCalls;
  /** Configured default daily token cap. */
  private final long maxTokens;
  /** Configured default daily cost cap. */
  private final BigDecimal maxCostUsd;

  /** @param repositoryParam policy persistence
   * @param maxCallsParam default daily call cap
   * @param maxTokensParam default daily token cap
   * @param maxCostUsdParam default daily cost cap */
  public GatewayBudgetPolicySeeder(GatewayBudgetRepository repositoryParam,
      @Value("${llm.gateway.budget.evaluator.max-calls}") long maxCallsParam,
      @Value("${llm.gateway.budget.evaluator.max-tokens}") long maxTokensParam,
      @Value("${llm.gateway.budget.evaluator.max-cost-usd}") BigDecimal maxCostUsdParam) {
    this.repository = repositoryParam;
    this.maxCalls = maxCallsParam;
    this.maxTokens = maxTokensParam;
    this.maxCostUsd = maxCostUsdParam;
  }

  /** Seeds only if no current policy exists. This preserves administrator changes.
   * @param args application startup arguments */
  @Override
  public void run(ApplicationArguments args) {
    repository.seedPolicy("EVALUATOR", maxCalls, maxTokens, maxCostUsd);
  }
}

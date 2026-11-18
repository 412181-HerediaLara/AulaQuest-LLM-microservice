package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class GatewayBudgetRestoreTest {

  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-10T15:30:00Z"), ZoneOffset.UTC);

  private static AiCallLogPort portReturning(List<AiDailyUsage> usage, AtomicReference<Instant> since) {
    return new AiCallLogPort() {
      @Override
      public void save(AiCallEntry entry) {
        throw new UnsupportedOperationException();
      }

      @Override
      public List<AiDailyUsage> successfulUsageSince(Instant sinceParam) {
        since.set(sinceParam);
        return usage;
      }
    };
  }

  @Test
  void restoreRebuildsCountersAndZeroesTheFunctionsNotPersisted() {
    var budget = new GatewayBudget(CLOCK);
    budget.record(ModelFunction.GENERATOR, BigDecimal.ONE);

    budget.restore(List.of(new AiDailyUsage(ModelFunction.TUTOR, 7, new BigDecimal("1.25000000"))));

    var tutor = budget.snapshot(ModelFunction.TUTOR);
    assertThat(tutor.calls()).isEqualTo(7);
    assertThat(tutor.costUsd()).isEqualByComparingTo("1.25");
    assertThat(budget.snapshot(ModelFunction.GENERATOR).calls()).isZero();
  }

  @Test
  void restoredExhaustedBudgetStillBlocksAfterRestart() {
    var budget = new GatewayBudget(CLOCK);

    budget.restore(List.of(new AiDailyUsage(ModelFunction.EVALUATOR, 1, new BigDecimal("40.0"))));

    assertThatThrownBy(() -> budget.check(ModelFunction.EVALUATOR)).isInstanceOf(BudgetExceededException.class);
  }

  // LLM-EP12-H02 · T5: el juez del corrector agotado sigue agotado después de reiniciar, y el
  // evaluador no hereda su consumo.
  @Test
  void restoredExhaustedGraderBudgetStillBlocksAndLeavesTheEvaluatorFree() {
    var budget = new GatewayBudget(CLOCK);
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER, new GatewayBudget.Limit(2, BigDecimal.TEN));
    var restorer = new GatewayBudgetRestorer(budget, portReturning(
        List.of(new AiDailyUsage(ModelFunction.OPEN_ANSWER_GRADER, 2, BigDecimal.ONE)),
        new AtomicReference<>()), CLOCK);

    restorer.run(null);

    assertThat(budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls()).isEqualTo(2);
    assertThatThrownBy(() -> budget.check(ModelFunction.OPEN_ANSWER_GRADER))
        .isInstanceOf(BudgetExceededException.class);
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isZero();
  }

  @Test
  void restorerLoadsTodaysUsageFromStartOfUtcDay() {
    var since = new AtomicReference<Instant>();
    var budget = new GatewayBudget(CLOCK);
    var restorer =
        new GatewayBudgetRestorer(
            budget,
            portReturning(List.of(new AiDailyUsage(ModelFunction.TUTOR, 3, new BigDecimal("0.5"))), since),
            CLOCK);

    restorer.run(null);

    assertThat(since.get()).isEqualTo(Instant.parse("2026-10-10T00:00:00Z"));
    assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isEqualTo(3);
  }

  @Test
  void restorerStartsWithZeroCountersIfTheDatabaseIsDown() {
    var budget = new GatewayBudget(CLOCK);
    var port =
        new AiCallLogPort() {
          @Override
          public void save(AiCallEntry entry) {
            throw new UnsupportedOperationException();
          }

          @Override
          public List<AiDailyUsage> successfulUsageSince(Instant since) {
            throw new DataAccessResourceFailureException("down");
          }
        };

    new GatewayBudgetRestorer(budget, port).run(null);

    assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isZero();
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Toda función de IA tiene presupuesto: una sin límite rompería {@code check} con NPE. */
class GatewayBudgetFunctionsTest {

  @ParameterizedTest
  @EnumSource(ModelFunction.class)
  void everyFunctionHasALimitAndCanBeCheckedAndRecorded(ModelFunction function) {
    GatewayBudget budget = new GatewayBudget();

    assertThatCode(() -> budget.check(function)).doesNotThrowAnyException();
    budget.record(function, BigDecimal.ONE);

    GatewayBudget.Snapshot snapshot = budget.snapshot(function);
    assertThat(snapshot.limit()).isNotNull();
    assertThat(snapshot.limit().maxCalls()).isPositive();
    assertThat(snapshot.calls()).isEqualTo(1);
  }

  @Test
  void socialModerationHasItsOwnBudgetSeparateFromTheTutorIntentClassifier() {
    GatewayBudget budget = new GatewayBudget();

    budget.record(ModelFunction.SOCIAL_MODERATION, BigDecimal.ONE);

    assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION).calls()).isEqualTo(1);
    assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION_BATCH).calls()).isZero();
    assertThat(budget.snapshot(ModelFunction.MODERATOR).calls()).isZero();
  }

  // LLM-EP12-H02 · T5: el juez del corrector y el evaluador no comparten contador.
  @Test
  void theOpenAnswerGraderHasItsOwnBudgetSeparateFromTheEvaluator() {
    GatewayBudget budget = new GatewayBudget();
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER, new GatewayBudget.Limit(1, BigDecimal.TEN));

    budget.record(ModelFunction.OPEN_ANSWER_GRADER, BigDecimal.ONE);

    assertThatThrownBy(() -> budget.check(ModelFunction.OPEN_ANSWER_GRADER))
        .isInstanceOf(BudgetExceededException.class);
    assertThatCode(() -> budget.check(ModelFunction.EVALUATOR)).doesNotThrowAnyException();
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isZero();
  }

  @Test
  void thePracticalGraderDoesNotSpendTheTutorEvaluatorBudget() {
    GatewayBudget budget = new GatewayBudget();
    budget.setLimit(ModelFunction.PRACTICAL_GRADER, new GatewayBudget.Limit(1, BigDecimal.TEN));

    budget.record(ModelFunction.PRACTICAL_GRADER, BigDecimal.ONE);

    assertThatThrownBy(() -> budget.check(ModelFunction.PRACTICAL_GRADER))
        .isInstanceOf(BudgetExceededException.class);
    assertThatCode(() -> budget.check(ModelFunction.EVALUATOR)).doesNotThrowAnyException();
  }

  // El copiloto de calibración tiene tope propio: agotarlo no afecta a GENERATOR ni al evaluador.
  @Test
  void theCalibrationCopilotRespectsItsOwnLimitWithoutAffectingOthers() {
    GatewayBudget budget = new GatewayBudget();
    budget.setLimit(ModelFunction.CALIBRATION_COPILOT, new GatewayBudget.Limit(1, BigDecimal.TEN));

    budget.record(ModelFunction.CALIBRATION_COPILOT, BigDecimal.ONE);

    assertThatThrownBy(() -> budget.check(ModelFunction.CALIBRATION_COPILOT))
        .isInstanceOf(BudgetExceededException.class);
    assertThatCode(() -> budget.check(ModelFunction.GENERATOR)).doesNotThrowAnyException();
    assertThatCode(() -> budget.check(ModelFunction.EVALUATOR)).doesNotThrowAnyException();
  }
}

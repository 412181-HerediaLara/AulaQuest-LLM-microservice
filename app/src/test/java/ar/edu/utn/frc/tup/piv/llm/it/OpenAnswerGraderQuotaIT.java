package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * LLM-EP12-H02 · T5: el juez del corrector gasta de su propio presupuesto diario, aparte del
 * evaluador. Agotado, el corrector cae al resultado sin IA con needs_review, como ante una caída
 * del proveedor, y el evaluador conserva el suyo intacto.
 */
class OpenAnswerGraderQuotaIT extends AbstractOpenAnswerGraderIT {

  private static final String GRADER_FUNCTION = "OPEN_ANSWER_GRADER";

  @Autowired private GatewayBudget budget;

  /** Límite de la función antes de cada prueba, para dejarlo como estaba. */
  private GatewayBudget.Limit original;

  @BeforeEach
  void theAnswerFallsInTheGrayZone() {
    when(similarity.similarity(anyString(), anyList(), any())).thenReturn(GRAY);
    original = budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).limit();
  }

  @AfterEach
  void restoreTheGraderLimit() {
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER, original);
  }

  // Con presupuesto, el juez usa el modelo del evaluador pero la llamada cuenta para el corrector.
  // El modelo fake del evaluador no responde con el formato del juez: queda para el docente.
  @Test
  void theJudgeCallCountsForTheGraderAndNotForTheEvaluator() throws Exception {
    int evaluatorCalls = budget.snapshot(ModelFunction.EVALUATOR).calls();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(graderCalls(GRADER_FUNCTION)).as("el juez pasó por el AI Gateway").isEqualTo(1);
    assertThat(graderCalls(ModelFunction.EVALUATOR.name())).isZero();
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isEqualTo(evaluatorCalls);
  }

  // Agotado su presupuesto, no se llama al modelo: queda el resultado sin IA, para el docente.
  @Test
  void anExhaustedGraderBudgetFallsBackWithoutAiAndLeavesTheEvaluatorIntact() throws Exception {
    exhaustTheGraderBudget();
    int evaluatorCalls = budget.snapshot(ModelFunction.EVALUATOR).calls();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"));

    assertThat(graderCalls(GRADER_FUNCTION, "BUDGET_EXCEEDED")).isEqualTo(1);
    assertThat(graderCalls(GRADER_FUNCTION, "OK")).isZero();
    assertThatCode(() -> budget.check(ModelFunction.EVALUATOR)).doesNotThrowAnyException();
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isEqualTo(evaluatorCalls);
  }

  // El contador es del día y compartido por el contexto: el límite queda justo en lo ya gastado.
  private void exhaustTheGraderBudget() {
    budget.record(ModelFunction.OPEN_ANSWER_GRADER, BigDecimal.ZERO);
    int spent = budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls();
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER, new GatewayBudget.Limit(spent, BigDecimal.TEN));
  }
}

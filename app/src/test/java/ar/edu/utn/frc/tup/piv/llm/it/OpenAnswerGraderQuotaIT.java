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
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetRestorer;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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
  @Autowired private GatewayBudgetRestorer restorer;

  /** Límite de la función antes de cada prueba, para dejarlo como estaba. */
  private GatewayBudget.Limit original;

  @BeforeEach
  void rememberTheGraderLimit() {
    original = budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).limit();
  }

  @AfterEach
  void restoreTheGraderLimit() {
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER, original);
  }

  // Con presupuesto, sin modelo propio usa el del evaluador, pero la llamada cuenta para el
  // corrector. El modelo fake responde en el formato de la rúbrica: corrige y el docente confirma.
  @Test
  void theRubricCallCountsForTheGraderAndNotForTheEvaluator() throws Exception {
    int evaluatorCalls = budget.snapshot(ModelFunction.EVALUATOR).calls();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.ai_outcome").value("APPLIED"))
        .andExpect(jsonPath("$.review_reason").value("RUBRIC_MET"))
        .andExpect(jsonPath("$.justification").value("Justificación fake con la rúbrica."))
        .andExpect(jsonPath("$.prompt_version").value("open-answer-rubric-v1"));

    assertThat(graderCalls(GRADER_FUNCTION)).as("la evaluación pasó por el AI Gateway").isEqualTo(1);
    assertThat(graderCalls(ModelFunction.EVALUATOR.name())).isZero();
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isEqualTo(evaluatorCalls);
  }

  // T7 · CA4: la fila del corrector atribuye dominio y curso, pero no guarda la respuesta del alumno
  // ni el enunciado. Se lee la fila entera como JSON para cubrir también columnas futuras.
  @Test
  void theGraderRowNeverStoresTheAnswerOrTheStatement() throws Exception {
    mvc.perform(correction(PARAPHRASE)).andExpect(status().isOk());

    List<String> rows = jdbc.queryForList(
        "select row_to_json(l)::text from llm.ai_call_log l where course_cohort_id = ? and domain = ?"
            + " and function_key = ?",
        String.class, COHORT, GRADER, GRADER_FUNCTION);
    assertThat(rows).as("la evaluación dejó su fila atribuida").isNotEmpty();
    assertThat(rows).noneMatch(row -> row.contains(PARAPHRASE) || row.contains(STATEMENT));
  }

  // Agotado su presupuesto, no se llama al modelo: es una falla (UNAVAILABLE) y queda el resultado
  // sin IA, para el docente.
  @Test
  void anExhaustedGraderBudgetIsUnavailableAndLeavesTheEvaluatorIntact() throws Exception {
    exhaustTheGraderBudget();
    int evaluatorCalls = budget.snapshot(ModelFunction.EVALUATOR).calls();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.ai_outcome").value("UNAVAILABLE"));

    assertThat(graderCalls(GRADER_FUNCTION, "BUDGET_EXCEEDED")).isEqualTo(1);
    assertThat(graderCalls(GRADER_FUNCTION, "OK")).isZero();
    assertThatCode(() -> budget.check(ModelFunction.EVALUATOR)).doesNotThrowAnyException();
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isEqualTo(evaluatorCalls);
  }

  // Un reinicio rearma el contador desde ai_call_log: el corrector sigue agotado y el evaluador no.
  @Test
  void aRestartRebuildsTheGraderCounterFromTheCallLog() throws Exception {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) values (?, 'OPEN_ANSWER_GRADER', 'fake', 'fake',"
            + " 'open_answer_grader', ?, true, 10, 10, 0, 5, 'OK', 1)",
        Timestamp.from(Instant.now()), COHORT);
    restorer.run(null);
    int restored = budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls();
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER, new GatewayBudget.Limit(restored, BigDecimal.TEN));

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.ai_outcome").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(restored).isPositive();
    assertThat(graderCalls(GRADER_FUNCTION, "BUDGET_EXCEEDED")).isEqualTo(1);
    assertThatCode(() -> budget.check(ModelFunction.EVALUATOR)).doesNotThrowAnyException();
  }

  // El contador es del día y compartido por el contexto: el límite queda justo en lo ya gastado.
  private void exhaustTheGraderBudget() {
    budget.record(ModelFunction.OPEN_ANSWER_GRADER, BigDecimal.ZERO);
    int spent = budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls();
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER, new GatewayBudget.Limit(spent, BigDecimal.TEN));
  }
}

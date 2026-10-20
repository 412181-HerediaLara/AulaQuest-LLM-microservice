package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * #240: los embeddings del corrector cuentan en el presupuesto del corrector (OPEN_ANSWER_GRADER),
 * no en el de EMBEDDING que usa el RAG. La similitud es la real, por el AI Gateway con el proveedor
 * fake; el juez y el modo del curso se simulan, como en los ITs de L7.
 */
class OpenAnswerEmbeddingBudgetIT extends AbstractOpenAnswerBudgetIT {

  private static final String GRADER_FUNCTION = ModelFunction.OPEN_ANSWER_GRADER.name();

  @Autowired private GatewayBudget budget;
  @Autowired private EmbeddingInvocationService embeddings;

  /** Límites antes de cada prueba, para dejarlos como estaban. */
  private final Map<ModelFunction, GatewayBudget.Limit> original = new EnumMap<>(ModelFunction.class);

  @BeforeEach
  void rememberTheLimits() {
    fixTotal("5.0000");
    for (ModelFunction function : new ModelFunction[] {
        ModelFunction.OPEN_ANSWER_GRADER, ModelFunction.EMBEDDING}) {
      original.put(function, budget.snapshot(function).limit());
    }
  }

  @AfterEach
  void restoreTheLimits() {
    original.forEach(budget::setLimit);
  }

  // Las llamadas de embeddings del corrector quedan con la función del corrector.
  @Test
  void theCorrectorEmbeddingsAreChargedToTheGrader() throws Exception {
    int ragCalls = budget.snapshot(ModelFunction.EMBEDDING).calls();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("AI"));

    assertThat(callsOf(GRADER_FUNCTION)).as("consulta y lote del corrector").isEqualTo(2);
    assertThat(callsOf(ModelFunction.EMBEDDING.name())).isZero();
    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isEqualTo(ragCalls);
  }

  // Con el presupuesto del corrector agotado no se vectoriza nada y queda el resultado sin IA.
  @Test
  void anExhaustedGraderBudgetStopsTheEmbeddingsToo() throws Exception {
    exhaust(ModelFunction.OPEN_ANSWER_GRADER);

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(outcomesOf(GRADER_FUNCTION, "BUDGET_EXCEEDED")).isEqualTo(1);
    assertThat(outcomesOf(GRADER_FUNCTION, "OK")).isZero();
    verifyNoInteractions(judge);
  }

  // Con el presupuesto del RAG agotado, el corrector sigue con IA, y el RAG sigue cortado.
  @Test
  void anExhaustedRagBudgetDoesNotStopTheCorrector() throws Exception {
    exhaust(ModelFunction.EMBEDDING);

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("AI"));

    assertThatThrownBy(() -> embeddings.embed("consulta del RAG", Duration.ofSeconds(5)))
        .isInstanceOf(BudgetExceededException.class);
  }

  // El contador es del día y compartido por el contexto: el límite queda justo en lo ya gastado.
  private void exhaust(ModelFunction function) {
    budget.record(function, BigDecimal.ZERO);
    int spent = budget.snapshot(function).calls();
    budget.setLimit(function, new GatewayBudget.Limit(spent, BigDecimal.TEN));
  }

  private int callsOf(String function) {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and domain = ?"
            + " and function_key = ?",
        Integer.class, COHORT, GRADER, function);
  }

  private int outcomesOf(String function, String outcome) {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and domain = ?"
            + " and function_key = ? and outcome = ?",
        Integer.class, COHORT, GRADER, function, outcome);
  }
}

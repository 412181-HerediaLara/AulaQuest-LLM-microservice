package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * L7 · L7.3 (G03): en un curso con IA y saldo, el camino con IA del corrector descuenta de la bolsa
 * del curso. No hay un descuento aparte: lo gastado es la suma del registro de llamadas, y cada
 * llamada queda ahí con el dominio del corrector y el curso.
 */
class OpenAnswerCorrectionBudgetIT extends AbstractOpenAnswerBudgetIT {

  // CA2 · Escenario 2: usa IA, la bolsa baja en el costo registrado y queda atribuido al curso.
  @Test
  void withBudgetLeftTheAiPathSpendsFromTheCourseAndIsRecorded() throws Exception {
    fixTotal("5.0000");
    spend("0.0100");
    BigDecimal before = consumed();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("AI"))
        .andExpect(jsonPath("$.ai_outcome").value("APPLIED"));

    assertThat(graderCalls()).as("la evaluación con rúbrica pasó por el AI Gateway").isEqualTo(1);
    assertThat(graderCost()).as("cada llamada tiene costo").isPositive();
    assertThat(consumed()).isEqualByComparingTo(before.add(graderCost()));
    Map<String, Object> call = jdbc.queryForList(
        "select * from llm.ai_call_log where course_cohort_id = ? and domain = ?",
        COHORT, GRADER).get(0);
    // #240: las llamadas del corrector cuentan en su presupuesto, no en el del RAG ni del evaluador.
    assertThat(call.get("function_key")).isEqualTo("OPEN_ANSWER_GRADER");
    assertThat(call.get("course_ai_enabled")).isEqualTo(true);
    assertThat(call.get("request_id")).isEqualTo("req-open-answer-budget-it");
  }

  // T7 · CA4: las filas del corrector atribuyen dominio y curso, pero no guardan la respuesta del
  // alumno ni el enunciado. Se lee cada fila entera como JSON para cubrir también columnas futuras.
  @Test
  void theGraderRowsNeverStoreTheAnswerOrTheStatement() throws Exception {
    fixTotal("5.0000");

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("AI"));

    List<String> rows = jdbc.queryForList(
        "select row_to_json(l)::text from llm.ai_call_log l where course_cohort_id = ? and domain = ?",
        String.class, COHORT, GRADER);
    assertThat(rows).as("la evaluación dejó su fila atribuida").isNotEmpty();
    assertThat(rows).noneMatch(row -> row.contains(PARAPHRASE) || row.contains(STATEMENT));
  }

  // CA4 · Escenario 3: en un curso sin IA no hay llamada al modelo, ni descuento, ni registro.
  @Test
  void aCourseWithoutAiNeitherCallsNorSpends() throws Exception {
    when(modes.modeOf(COHORT)).thenReturn(CourseAiMode.NO_AI);
    fixTotal("5.0000");
    BigDecimal before = consumed();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.ai_outcome").value("NOT_APPLIED"))
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(graderCalls()).isZero();
    assertThat(consumed()).isEqualByComparingTo(before);
  }
}

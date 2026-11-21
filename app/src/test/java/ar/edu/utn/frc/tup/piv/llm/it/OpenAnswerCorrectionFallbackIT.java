package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.AiCorrectionRefiner;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * L7 · L7.4 (G03): la caída del corrector al camino sin IA, contra PostgreSQL real. Con la bolsa
 * del curso agotada o sin dato de modo no hay llamada a ningún modelo ni consumo, y la respuesta
 * sale para el docente; ninguna salida sin IA se da por buena.
 */
class OpenAnswerCorrectionFallbackIT extends AbstractOpenAnswerBudgetIT {

  @Autowired private AiCorrectionRefiner refiner;

  // CA1, CA3 · Escenario 1: bolsa agotada en un curso con IA, sin IA y para el docente.
  @Test
  void anExhaustedBudgetFallsBackWithoutAiAndGoesToTheTeacher() throws Exception {
    fixTotal("0.0100");
    spend("0.0100");
    BigDecimal before = consumed();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"))
        .andExpect(jsonPath("$.ai_outcome").value("UNAVAILABLE"));

    assertThat(graderCalls()).as("no se llamó al modelo").isZero();
    assertThat(consumed()).isEqualByComparingTo(before);
  }

  // CA5: un curso sin dato de modo usa el camino sin IA y no descuenta. No se sabe si usa IA: es una
  // falla (UNAVAILABLE), no una decisión, así que Tema 04 lo puede volver a pedir.
  @Test
  void aCourseWithoutModeDataNeitherCallsNorSpends() throws Exception {
    when(modes.modeOf(COHORT)).thenReturn(CourseAiMode.UNKNOWN);
    fixTotal("5.0000");
    BigDecimal before = consumed();

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.ai_outcome").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.needs_review").value(true));

    assertThat(graderCalls()).isZero();
    assertThat(consumed()).isEqualByComparingTo(before);
  }

  // Teóricos guarda el resultado sin IA como respaldo cuando la IA falla: tiene que venir el
  // veredicto léxico completo, sin nada del camino con IA.
  @Test
  void anUnavailableAnswerCarriesTheFullLexicalVerdict() throws Exception {
    fixTotal("0.0100");
    spend("0.0100");

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.ai_outcome").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.reference_kind").value("GENERATOR_SOURCE"))
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"))
        .andExpect(jsonPath("$.coverage").isNumber())
        .andExpect(jsonPath("$.matched_terms").isNotEmpty())
        .andExpect(jsonPath("$.missing_terms").isNotEmpty())
        .andExpect(jsonPath("$.suspect_answer").value(false))
        .andExpect(jsonPath("$.corrector_version").value("open-answer-no-ai-v7"))
        .andExpect(jsonPath("$.score").doesNotExist())
        .andExpect(jsonPath("$.justification").doesNotExist())
        .andExpect(jsonPath("$.criteria_scores").doesNotExist());
  }

  // Sin material y sin dato de modo del curso: el respaldo es NO_SUPPORT, sin coverage y sin
  // términos encontrados.
  @Test
  void anUnavailableAnswerWithoutMaterialHasNoCoverage() throws Exception {
    when(modes.modeOf(SampleCourseMaterial.OTHER_COHORT)).thenReturn(CourseAiMode.UNKNOWN);

    mvc.perform(correctionIn(SampleCourseMaterial.OTHER_COHORT, PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.ai_outcome").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.reference_kind").value("NONE"))
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("NO_SUPPORT"))
        .andExpect(jsonPath("$.coverage").doesNotExist())
        .andExpect(jsonPath("$.matched_terms").isEmpty());
  }

  // El corte depende del interruptor del corrector: apagado, la bolsa gastada no lo frena.
  @Test
  void withTheCorrectorCutOffAnExhaustedCourseStillUsesAi() throws Exception {
    Object configured = ReflectionTestUtils.getField(refiner, "budget");
    ReflectionTestUtils.setField(refiner, "budget", CourseBudgetGate.disabled());
    try {
      fixTotal("0.0100");
      spend("0.0100");

      mvc.perform(correction(PARAPHRASE))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.correction_path").value("AI"))
          .andExpect(jsonPath("$.ai_outcome").value("APPLIED"));

      assertThat(graderCalls()).isPositive();
    } finally {
      ReflectionTestUtils.setField(refiner, "budget", configured);
    }
  }
}

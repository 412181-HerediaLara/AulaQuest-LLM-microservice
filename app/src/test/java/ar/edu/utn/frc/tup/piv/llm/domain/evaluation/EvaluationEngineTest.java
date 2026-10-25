package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import org.junit.jupiter.api.Test;

/** El modo que informa Cursos elige el motor: sin IA no se evalúa y sin dato
 * el intento espera estacionado. */
class EvaluationEngineTest {

  @Test
  void aCourseWithAiIsEvaluatedByTheModel() {
    assertThat(EvaluationEngine.forCourse(CourseAiMode.AI_ENABLED))
        .isEqualTo(EvaluationEngine.MODEL);
  }

  @Test
  void aCourseWithoutAiIsNotEvaluatedByAnyEngine() {
    assertThat(EvaluationEngine.forCourse(CourseAiMode.NO_AI)).isEqualTo(EvaluationEngine.NONE);
  }

  @Test
  void anUnknownCourseWaitsParkedInsteadOfBeingSkipped() {
    assertThat(EvaluationEngine.forCourse(CourseAiMode.UNKNOWN))
        .isEqualTo(EvaluationEngine.RULES);
    assertThat(EvaluationEngine.forCourse(null)).isEqualTo(EvaluationEngine.RULES);
  }

  @Test
  void eachEngineMapsBackToTheCourseModeThatChoseIt() {
    for (CourseAiMode mode : CourseAiMode.values()) {
      assertThat(EvaluationEngine.forCourse(mode).courseMode()).isEqualTo(mode);
    }
  }
}

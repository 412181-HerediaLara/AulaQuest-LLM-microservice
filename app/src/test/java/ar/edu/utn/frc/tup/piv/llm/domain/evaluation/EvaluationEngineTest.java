package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import org.junit.jupiter.api.Test;

/** D1: el modo que informa Cursos elige el motor; sin dato se evalúa con reglas. */
class EvaluationEngineTest {

  @Test
  void aCourseWithAiIsEvaluatedByTheModel() {
    assertThat(EvaluationEngine.forCourse(CourseAiMode.AI_ENABLED))
        .isEqualTo(EvaluationEngine.MODEL);
  }

  @Test
  void aCourseWithoutAiIsEvaluatedByTheRules() {
    assertThat(EvaluationEngine.forCourse(CourseAiMode.NO_AI)).isEqualTo(EvaluationEngine.RULES);
  }

  @Test
  void anUnknownCourseUsesTheRulesUnderD1() {
    assertThat(EvaluationEngine.forCourse(CourseAiMode.UNKNOWN))
        .isEqualTo(EvaluationEngine.RULES);
    assertThat(EvaluationEngine.forCourse(null)).isEqualTo(EvaluationEngine.RULES);
  }
}

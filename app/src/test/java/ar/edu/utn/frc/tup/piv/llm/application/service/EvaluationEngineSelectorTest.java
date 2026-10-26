package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El motor sale del dato de Cursos: sin IA no se evalúa; sin dato, con un
 * dato nulo o con Cursos caído el intento espera. Contarlo es de quien actúa. */
class EvaluationEngineSelectorTest {
  private final UUID course = UUID.randomUUID();
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final EvaluationEngineSelector selector = new EvaluationEngineSelector(modes);

  @Test
  void aCourseWithAiUsesTheModel() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);

    assertThat(selector.engineFor(course)).isEqualTo(EvaluationEngine.MODEL);
  }

  @Test
  void aCourseWithoutAiIsSkipped() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);

    assertThat(selector.engineFor(course)).isEqualTo(EvaluationEngine.NONE);
  }

  @Test
  void withoutDataFromCoursesTheAttemptWaitsWithTheRulesEngine() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);

    assertThat(selector.engineFor(course)).isEqualTo(EvaluationEngine.RULES);
  }

  @Test
  void aNullModeIsTreatedAsUnknown() {
    when(modes.modeOf(course)).thenReturn(null);

    assertThat(selector.engineFor(course)).isEqualTo(EvaluationEngine.RULES);
  }

  @Test
  void aFailureReadingTheModeWaitsInsteadOfSkippingTheAttempt() {
    when(modes.modeOf(course)).thenThrow(new IllegalStateException("cursos caído"));

    assertThat(selector.engineFor(course)).isEqualTo(EvaluationEngine.RULES);
  }

  @Test
  void theModelOnlySelectorNeverAsksCourses() {
    var modelOnly = EvaluationEngineSelector.modelOnly();

    assertThat(modelOnly.engineFor(course)).isEqualTo(EvaluationEngine.MODEL);
    assertThat(modelOnly.courseMode(course)).isEqualTo(CourseAiMode.AI_ENABLED);
  }

  @Test
  void theParkedCourseModeIsReadAsIsAndAFailureIsUnknown() {
    UUID noAi = UUID.randomUUID();
    UUID unknown = UUID.randomUUID();
    UUID failing = UUID.randomUUID();
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    when(modes.modeOf(noAi)).thenReturn(CourseAiMode.NO_AI);
    when(modes.modeOf(unknown)).thenReturn(CourseAiMode.UNKNOWN);
    when(modes.modeOf(failing)).thenThrow(new IllegalStateException("cursos caído"));

    assertThat(selector.courseMode(course)).isEqualTo(CourseAiMode.AI_ENABLED);
    assertThat(selector.courseMode(noAi)).isEqualTo(CourseAiMode.NO_AI);
    assertThat(selector.courseMode(unknown)).isEqualTo(CourseAiMode.UNKNOWN);
    assertThat(selector.courseMode(failing)).isEqualTo(CourseAiMode.UNKNOWN);
  }
}

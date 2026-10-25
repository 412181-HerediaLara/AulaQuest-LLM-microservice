package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Qué funciones admiten un modelo asignado (global y por curso). */
class ModelFunctionAssignableTest {

  @Test
  void onlyTheModerationQueueAndBatchAreNotAssignable() {
    assertThat(Arrays.stream(ModelFunction.values()).filter(f -> !f.assignable()))
        .containsExactlyInAnyOrder(
            ModelFunction.SOCIAL_MODERATION_QUEUE,
            ModelFunction.SOCIAL_MODERATION_BATCH);
  }

  // D6 (registro 2026-10-23): el corrector deja de compartir el modelo del evaluador del tutor.
  @Test
  void theOpenAnswerGraderHasAModelOfItsOwnApartFromTheTutorEvaluator() {
    assertThat(ModelFunction.OPEN_ANSWER_GRADER.assignable()).isTrue();
    assertThat(ModelFunction.OPEN_ANSWER_GRADER.courseAssignable()).isTrue();
    assertThat(ModelFunction.OPEN_ANSWER_GRADER).isNotEqualTo(ModelFunction.EVALUATOR);
  }

  @Test
  void authoringIsAssignableGloballyAndByCourse() {
    assertThat(ModelFunction.AUTHORING.assignable()).isTrue();
    assertThat(ModelFunction.AUTHORING.courseAssignable()).isTrue();
  }

  @Test
  void socialModerationIsAssignedGloballyButNotByACourse() {
    assertThat(ModelFunction.SOCIAL_MODERATION.assignable()).isTrue();
    assertThat(Arrays.stream(ModelFunction.values()).filter(f -> f.assignable() && !f.courseAssignable()))
        .containsExactly(ModelFunction.SOCIAL_MODERATION);
  }

  @Test
  void thePracticalGraderHasAModelOfItsOwnApartFromTheTutorEvaluator() {
    assertThat(ModelFunction.PRACTICAL_GRADER.assignable()).isTrue();
    assertThat(ModelFunction.PRACTICAL_GRADER.courseAssignable()).isTrue();
    assertThat(ModelFunction.PRACTICAL_GRADER).isNotEqualTo(ModelFunction.EVALUATOR);
  }
}

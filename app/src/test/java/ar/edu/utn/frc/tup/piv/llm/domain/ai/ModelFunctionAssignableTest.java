package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Qué funciones admiten un modelo asignado (global y por curso). */
class ModelFunctionAssignableTest {

  @Test
  void onlySocialModerationAndTheOpenAnswerGraderAreNotAssignable() {
    assertThat(Arrays.stream(ModelFunction.values()).filter(f -> !f.assignable()))
        .containsExactlyInAnyOrder(
            ModelFunction.SOCIAL_MODERATION,
            ModelFunction.SOCIAL_MODERATION_QUEUE,
            ModelFunction.SOCIAL_MODERATION_BATCH,
            ModelFunction.OPEN_ANSWER_GRADER);
  }

  @Test
  void thePracticalGraderHasAModelOfItsOwnApartFromTheTutorEvaluator() {
    assertThat(ModelFunction.PRACTICAL_GRADER.assignable()).isTrue();
    assertThat(ModelFunction.PRACTICAL_GRADER).isNotEqualTo(ModelFunction.EVALUATOR);
  }
}

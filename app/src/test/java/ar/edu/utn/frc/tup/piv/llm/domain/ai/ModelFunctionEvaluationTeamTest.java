package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Las funciones del equipo de evaluación: B y el árbitro, configurables como las demás. */
class ModelFunctionEvaluationTeamTest {
  private final ModelResponseSchema schema = new ModelResponseSchema();

  @Test
  void onlyEvaluatorBAndTheArbiterAreTeamFunctions() {
    assertThat(Arrays.stream(ModelFunction.values()).filter(ModelFunction::evaluationTeam))
        .containsExactly(ModelFunction.EVALUATOR_B, ModelFunction.EVALUATOR_ARBITER);
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, names = {"EVALUATOR_B", "EVALUATOR_ARBITER"})
  void teamFunctionsAreAssignableGloballyAndByCourseWithoutBackupsAndWithAnOwnBreaker(ModelFunction function) {
    assertThat(function.assignable()).isTrue();
    assertThat(function.courseAssignable()).isTrue();
    assertThat(function.supportsBackups()).isFalse();
    assertThat(function.maxBackups()).isZero();
    assertThat(function.ownBreaker()).isTrue();
    assertThat(function.tutorProfile()).isFalse();
    assertThat(function).isNotEqualTo(ModelFunction.EVALUATOR);
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, names = {"EVALUATOR_B", "EVALUATOR_ARBITER"})
  void teamResponsesMustBeAJsonObjectAndAreExtractedFromMarkdown(ModelFunction function) {
    assertThat(schema.normalize(function, "```json\n{\"a\":1}\n```")).isEqualTo("{\"a\":1}");
    assertThatCode(() -> schema.validate(function, "{\"a\":1}")).doesNotThrowAnyException();
    assertThatThrownBy(() -> schema.validate(function, " ")).isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(function, "[1]")).isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(function, "{no")).isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(function, null)).isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void aTruncatedTeamResponseIsRejectedLikeAnEvaluatorOne() {
    var truncated = new ModelInvocationResult("{", "p", "m")
        .withCompletion(new ModelInvocationResult.Completion(ModelRun.FinishReason.LENGTH, null));

    assertThatThrownBy(() -> TruncatedModelResponseException.rejectTruncatedEvaluator(
        ModelFunction.EVALUATOR_B, truncated)).isInstanceOf(TruncatedModelResponseException.class);
  }
}

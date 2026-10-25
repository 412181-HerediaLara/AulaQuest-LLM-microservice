package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Cierre de la generación: motivo de fin y razonamiento, sin perderlos al
 * agregar contexto, y el rechazo de un evaluador truncado. */
class ModelInvocationResultCompletionTest {
  private static final ModelInvocationResult.Completion CUT =
      new ModelInvocationResult.Completion(ModelRun.FinishReason.LENGTH, 30);

  @Test
  void withoutACompletionTheFinishIsUnknown() {
    var result = new ModelInvocationResult("{}", "fake", "m");

    assertThat(result.completion()).isEqualTo(ModelInvocationResult.Completion.UNKNOWN);
    assertThat(result.truncated()).isFalse();
  }

  @Test
  void theCompletionSurvivesTheEvaluatorContext() {
    var result = new ModelInvocationResult("{}", "fake", "m", 1, 2).withCompletion(CUT);
    var context = new ModelInvocationResult.EvaluatorContext(UUID.randomUUID(), "hash", null, "s", "u");

    var withContext = ModelInvocationResult.withEvaluatorContext(result, context);

    assertThat(withContext.completion()).isEqualTo(CUT);
    assertThat(withContext.truncated()).isTrue();
    assertThat(withContext.invocationId()).isEqualTo(result.invocationId());
    assertThat(withContext.profileHash()).isEqualTo("hash");
  }

  @Test
  void onlyATruncatedEvaluatorReplyIsRejected() {
    var cut = new ModelInvocationResult("{}", "fake", "m").withCompletion(CUT);
    var done = new ModelInvocationResult("{}", "fake", "m")
        .withCompletion(new ModelInvocationResult.Completion(ModelRun.FinishReason.STOP, null));

    assertThatThrownBy(() -> TruncatedModelResponseException.rejectTruncatedEvaluator(ModelFunction.EVALUATOR, cut))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessage(TruncatedModelResponseException.DETAIL);
    assertThatCode(() -> TruncatedModelResponseException.rejectTruncatedEvaluator(ModelFunction.EVALUATOR, done))
        .doesNotThrowAnyException();
    assertThatCode(() -> TruncatedModelResponseException.rejectTruncatedEvaluator(ModelFunction.TUTOR, cut))
        .doesNotThrowAnyException();
  }
}

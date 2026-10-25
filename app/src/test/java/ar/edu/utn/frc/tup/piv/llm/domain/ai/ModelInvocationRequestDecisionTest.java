package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.LinkedHashMap;
import org.junit.jupiter.api.Test;

/** Verifica los constructores y el metodo withDecision de ModelInvocationRequest. */
class ModelInvocationRequestDecisionTest {

  private static DecisionQuestion sampleQuestion() {
    var criteria = new LinkedHashMap<String, String>();
    criteria.put("yes", "Si");
    criteria.put("no", "No");
    return new DecisionQuestion("intent", "Clasifica", criteria, "mensaje del alumno");
  }

  @Test
  void fourArgConstructorLeavesDecisionNull() {
    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system", "prompt", Duration.ofSeconds(1));

    assertThat(request.decision()).isNull();
    assertThat(request.modelId()).isNull();
    assertThat(request.providerRetriesAllowed()).isTrue();
  }

  @Test
  void fiveArgConstructorLeavesDecisionNull() {
    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system", "prompt", Duration.ofSeconds(1), "model-id");

    assertThat(request.decision()).isNull();
    assertThat(request.modelId()).isEqualTo("model-id");
    assertThat(request.providerRetriesAllowed()).isTrue();
  }

  @Test
  void sixArgConstructorLeavesDecisionNull() {
    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system", "prompt", Duration.ofSeconds(1), "model-id", false);

    assertThat(request.decision()).isNull();
    assertThat(request.providerRetriesAllowed()).isFalse();
  }

  @Test
  void sevenArgCanonicalConstructorSetsDecision() {
    var question = sampleQuestion();
    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system", "prompt", Duration.ofSeconds(1), "model-id", true, question);

    assertThat(request.decision()).isSameAs(question);
  }

  @Test
  void withDecisionReturnsCopyWithDecision() {
    var base = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system", "prompt", Duration.ofSeconds(1), "model-id");
    var question = sampleQuestion();

    var withDecision = base.withDecision(question);

    assertThat(withDecision.decision()).isSameAs(question);
    assertThat(withDecision.function()).isEqualTo(base.function());
    assertThat(withDecision.systemPrompt()).isEqualTo(base.systemPrompt());
    assertThat(withDecision.userPrompt()).isEqualTo(base.userPrompt());
    assertThat(withDecision.timeout()).isEqualTo(base.timeout());
    assertThat(withDecision.modelId()).isEqualTo(base.modelId());
    assertThat(withDecision.providerRetriesAllowed()).isEqualTo(base.providerRetriesAllowed());
    // el original no cambia
    assertThat(base.decision()).isNull();
  }

  @Test
  void withDecisionCanSetNull() {
    var question = sampleQuestion();
    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system", "prompt", Duration.ofSeconds(1), "model-id", true, question);

    var cleared = request.withDecision(null);

    assertThat(cleared.decision()).isNull();
  }
}

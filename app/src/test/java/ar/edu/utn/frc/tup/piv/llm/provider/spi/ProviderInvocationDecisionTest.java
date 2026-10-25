package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.LinkedHashMap;
import org.junit.jupiter.api.Test;

/** Verifica los constructores y withDecision de ProviderInvocation con soporte de DecisionRequest. */
class ProviderInvocationDecisionTest {

  private static final InferenceSettings SETTINGS = new InferenceSettings(
      "runtime-v2", null, null, null, null, false, 512);

  private static DecisionRequest sampleDecision() {
    var criteria = new LinkedHashMap<String, String>();
    criteria.put("yes", "Si");
    criteria.put("no", "No");
    return new DecisionRequest("estado del alumno", "intent", "Clasifica", criteria);
  }

  @Test
  void fourArgConstructorLeavesDecisionNull() {
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS, Duration.ofSeconds(2));

    assertThat(invocation.decision()).isNull();
    assertThat(invocation.remainingTime()).isNull();
    assertThat(invocation.providerRetriesAllowed()).isTrue();
  }

  @Test
  void fiveArgConstructorLeavesDecisionNull() {
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS,
        Duration.ofSeconds(2), () -> Duration.ofMillis(500));

    assertThat(invocation.decision()).isNull();
    assertThat(invocation.remainingTime()).isNotNull();
    assertThat(invocation.providerRetriesAllowed()).isTrue();
  }

  @Test
  void sixArgConstructorLeavesDecisionNull() {
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS,
        Duration.ofSeconds(2), () -> Duration.ofMillis(500), false);

    assertThat(invocation.decision()).isNull();
    assertThat(invocation.providerRetriesAllowed()).isFalse();
  }

  @Test
  void sevenArgCanonicalConstructorSetsDecision() {
    var decision = sampleDecision();
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS,
        Duration.ofSeconds(2), null, true, decision);

    assertThat(invocation.decision()).isSameAs(decision);
  }

  @Test
  void withDecisionReturnsCopyWithDecision() {
    var base = new ProviderInvocation("model", "prompt", SETTINGS, Duration.ofSeconds(2));
    var decision = sampleDecision();

    var withDecision = base.withDecision(decision);

    assertThat(withDecision.decision()).isSameAs(decision);
    assertThat(withDecision.modelId()).isEqualTo(base.modelId());
    assertThat(withDecision.prompt()).isEqualTo(base.prompt());
    assertThat(withDecision.settings()).isEqualTo(base.settings());
    assertThat(withDecision.timeout()).isEqualTo(base.timeout());
    // el original no cambia
    assertThat(base.decision()).isNull();
  }

  @Test
  void withDecisionCanSetNull() {
    var decision = sampleDecision();
    var invocation = new ProviderInvocation("model", "prompt", SETTINGS,
        Duration.ofSeconds(2), null, true, decision);

    var cleared = invocation.withDecision(null);

    assertThat(cleared.decision()).isNull();
  }
}

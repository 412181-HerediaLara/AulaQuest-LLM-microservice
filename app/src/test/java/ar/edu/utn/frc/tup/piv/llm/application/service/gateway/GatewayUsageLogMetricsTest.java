package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class GatewayUsageLogMetricsTest {

  private static final String TOKENS_METRIC = "llm.gateway.tokens";

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final GatewayUsageLog log = new GatewayUsageLog(registry, new GatewayProperties());

  private CallOutcome outcome(String provider, String model, int inTok, int outTok, Outcome result) {
    return new CallOutcome(
        new CallIdentity(ModelFunction.EVALUATOR, provider, model),
        new CallMetrics(100L, result, inTok, outTok, 1));
  }

  @Test
  void nullProviderFallsBackToUnknownTag() {
    log.record(outcome(null, "model-x", 10, 5, Outcome.OK));
    assertThat(
            registry
                .counter(TOKENS_METRIC,
                    "function", "evaluator", "provider", "unknown", "model", "model-x",
                    "direction", "input")
                .count())
        .isEqualTo(10.0);
  }

  @Test
  void nullModelFallsBackToUnknownTag() {
    log.record(outcome("groq", null, 10, 5, Outcome.OK));
    assertThat(
            registry
                .counter(TOKENS_METRIC,
                    "function", "evaluator", "provider", "groq", "model", "unknown",
                    "direction", "output")
                .count())
        .isEqualTo(5.0);
  }

  @Test
  void inputAndOutputTokensAreCountedSeparately() {
    log.record(outcome("groq", "llama3", 20, 8, Outcome.OK));
    assertThat(
            registry
                .counter(TOKENS_METRIC,
                    "function", "evaluator", "provider", "groq", "model", "llama3",
                    "direction", "input")
                .count())
        .isEqualTo(20.0);
    assertThat(
            registry
                .counter(TOKENS_METRIC,
                    "function", "evaluator", "provider", "groq", "model", "llama3",
                    "direction", "output")
                .count())
        .isEqualTo(8.0);
  }

  @Test
  void costCounterHasProviderAndModelTags() {
    log.record(outcome("openai-compatible", "gpt-4o", 1000, 0, Outcome.OK));
    assertThat(
            registry.getMeters().stream()
                .filter(m -> m.getId().getName().equals("llm.gateway.cost.usd"))
                .anyMatch(
                    m ->
                        "openai-compatible".equals(m.getId().getTag("provider"))
                            && "gpt-4o".equals(m.getId().getTag("model"))))
        .isTrue();
  }

  @Test
  void zeroTokensDoNotPublishCounter() {
    log.record(outcome("groq", "llama3", 0, 0, Outcome.OK));
    assertThat(
            registry.getMeters().stream()
                .filter(m -> m.getId().getName().equals(TOKENS_METRIC))
                .count())
        .isZero();
  }
  @Test
  void tracksUnattributedCallsWithoutRelabelingThemAsPlatform() {
    log.record(outcome("groq", "model", 10, 1, Outcome.OK));
    assertThat(registry.get("llm.gateway.unattributed").tag("function", "evaluator")
        .counter().count()).isEqualTo(1);
    var attribution = new ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution(
        ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM, null, null);
    AiCallScope.with(attribution, () -> {
      log.record(outcome("groq", "model", 10, 1, Outcome.OK));
      return null;
    });
    assertThat(registry.get("llm.gateway.unattributed").tag("function", "evaluator")
        .counter().count()).isEqualTo(1);
    assertThat(AiCallScope.current()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution.NONE);
  }

}

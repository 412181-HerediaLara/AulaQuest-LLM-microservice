package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCallMarkupEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ToolCallMarkupMetricsTest {
  @AfterEach
  void reset() {
    ToolCallMarkupEvents.register(null);
  }

  @Test
  void countsEachDetectionByProviderModelDialectAndOutcome() {
    var registry = new SimpleMeterRegistry();
    new ToolCallMarkupMetrics(registry);

    ToolCallMarkupEvents.publish(new ToolCallMarkupEvents.Event(
        "openai-compatible", "deepseek-v4.1-flash", "dsml", ToolCallMarkupEvents.Outcome.NORMALIZED));
    ToolCallMarkupEvents.publish(new ToolCallMarkupEvents.Event(
        "openai-compatible", "deepseek-v4.1-flash", "dsml", ToolCallMarkupEvents.Outcome.NORMALIZED));
    ToolCallMarkupEvents.publish(new ToolCallMarkupEvents.Event(
        "openai-compatible", "deepseek-v4.1-flash", "dsml", ToolCallMarkupEvents.Outcome.UNPARSED));

    assertThat(registry.get(ToolCallMarkupMetrics.METRIC).tag("outcome", "normalized").counter().count())
        .isEqualTo(2.0);
    assertThat(registry.get(ToolCallMarkupMetrics.METRIC).tag("outcome", "unparsed")
        .tag("model", "deepseek-v4.1-flash").tag("provider", "openai-compatible").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void blankTagsBecomeUnknownAndASinkFailureNeverPropagates() {
    var registry = new SimpleMeterRegistry();
    new ToolCallMarkupMetrics(registry);

    ToolCallMarkupEvents.publish(new ToolCallMarkupEvents.Event(
        null, " ", null, ToolCallMarkupEvents.Outcome.UNPARSED));
    assertThat(registry.get(ToolCallMarkupMetrics.METRIC).tag("model", "unknown").counter().count())
        .isEqualTo(1.0);

    ToolCallMarkupEvents.register(event -> {
      throw new IllegalStateException("sink down");
    });
    ToolCallMarkupEvents.publish(new ToolCallMarkupEvents.Event(
        "p", "m", "d", ToolCallMarkupEvents.Outcome.NORMALIZED));
  }
}

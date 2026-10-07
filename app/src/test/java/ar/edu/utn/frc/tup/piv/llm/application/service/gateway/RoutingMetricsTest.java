package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RoutingMetricsTest {
  @Test
  void countsActualTransitionAndOneFinalOutcomeWithoutUniqueTags() {
    var meters = new SimpleMeterRegistry();
    UUID backup = UUID.randomUUID();
    var actor = new CallerIdentity("chat-service", UUID.randomUUID(), "ABC", null);
    var event = new RoutingAuditEvent(UUID.randomUUID(), actor,
        new RoutingAuditEvent.Summary(ModelFunction.TUTOR, RoutingAuditEvent.Outcome.SUCCESS,
            backup, 42, false), List.of(
            attempt(0, UUID.randomUUID(), RoutingAuditEvent.Result.FAILED),
            attempt(1, backup, RoutingAuditEvent.Result.SUCCESS)));

    new RoutingMetrics(meters).record(event);

    assertThat(meters.get("llm.gateway.routing.failovers").counter().count()).isEqualTo(1);
    assertThat(meters.get("llm.gateway.routing.results").counter().count()).isEqualTo(1);
    assertThat(meters.get("llm.gateway.routing.duration").timer().count()).isEqualTo(1);
    assertThat(meters.getMeters()).allSatisfy(meter -> {
      assertThat(meter.getId().getTags()).extracting(tag -> tag.getKey())
          .isSubsetOf("function", "outcome", "final_position", "recovery");
      assertThat(meter.getId().getTags()).extracting(tag -> tag.getValue())
          .doesNotContain("ABC", backup.toString(), actor.delegatedUserId().toString());
    });
  }

  @Test
  void exhaustionIsCountedOnce() {
    var meters = new SimpleMeterRegistry();
    var event = new RoutingAuditEvent(UUID.randomUUID(), null,
        new RoutingAuditEvent.Summary(ModelFunction.TUTOR, RoutingAuditEvent.Outcome.EXHAUSTED,
            null, 30, false),
        List.of(attempt(0, UUID.randomUUID(), RoutingAuditEvent.Result.FAILED)));

    new RoutingMetrics(meters).record(event);

    assertThat(meters.get("llm.gateway.routing.exhaustions").counter().count()).isEqualTo(1);
  }

  private static RoutingAuditEvent.Attempt attempt(
      int priority, UUID deploymentId, RoutingAuditEvent.Result result) {
    return new RoutingAuditEvent.Attempt(
        new RoutingAuditEvent.Target(priority, deploymentId, "fake", "model"),
        result, 10, null);
  }
}

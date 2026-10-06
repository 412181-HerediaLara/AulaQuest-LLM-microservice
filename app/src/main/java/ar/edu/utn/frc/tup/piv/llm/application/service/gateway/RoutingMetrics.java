package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Outcome;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Métricas por operación, con etiquetas de vocabulario cerrado. */
@Component
public final class RoutingMetrics {
  /** Nombre de etiqueta común a todas las series de routing. */
  private static final String FUNCTION_TAG = "function";
  /** Registro Micrometer opcional. */
  private final MeterRegistry meters;

  /** @param metersParam registro opcional de métricas */
  @Autowired
  public RoutingMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    meters = metersParam;
  }

  /** Registra cada transición real y el resultado final una sola vez.
   * @param event historia cerrada de routing */
  public void record(RoutingAuditEvent event) {
    if (meters == null) {
      return;
    }
    String function = event.summary().function().name().toLowerCase(java.util.Locale.ROOT);
    int transitions = Math.max(0, event.attempts().size() - 1);
    if (transitions > 0) {
      meters.counter("llm.gateway.routing.failovers", FUNCTION_TAG, function).increment(transitions);
    }
    if (event.summary().outcome() == Outcome.EXHAUSTED) {
      meters.counter("llm.gateway.routing.exhaustions", FUNCTION_TAG, function).increment();
    }
    String finalPosition = event.summary().finalDeploymentId() == null ? "none"
        : event.attempts().stream()
            .filter(attempt -> event.summary().finalDeploymentId().equals(attempt.target().deploymentId()))
            .findFirst().map(attempt -> attempt.target().priority() == 0 ? "primary" : "backup")
            .orElse("none");
    String outcome = event.summary().outcome().name().toLowerCase(java.util.Locale.ROOT);
    meters.counter("llm.gateway.routing.results", FUNCTION_TAG, function, "outcome", outcome,
        "final_position", finalPosition, "recovery", event.summary().returnToPrimary() ? "returned" : "no")
        .increment();
    meters.timer("llm.gateway.routing.duration", FUNCTION_TAG, function, "outcome", outcome)
        .record(Duration.ofMillis(event.summary().durationMs()));
  }
}

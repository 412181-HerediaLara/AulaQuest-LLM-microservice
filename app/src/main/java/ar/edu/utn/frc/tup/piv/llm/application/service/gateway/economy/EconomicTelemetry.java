package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** Métricas diagnósticas, independientes de la liquidación monetaria. */
@Component
public final class EconomicTelemetry {
  /** Registro con etiquetas de cardinalidad acotada. */
  private final MeterRegistry registry;

  /** @param registryParam registro del servicio */
  public EconomicTelemetry(MeterRegistry registryParam) {
    this.registry = registryParam;
  }

  /** @param evidence resultado físico
   * @param price snapshot aplicado, quizá desconocido */
  public void physical(PhysicalEvidence evidence, PriceSnapshot price) {
    registry.counter("llm.gateway.economy.physical.observations", "outcome", evidence.outcome().name(),
        "usage", evidence.usage().quality().name()).increment();
    var cost = evidence.cost(price);
    registry.counter("llm.gateway.economy.physical.cost.quality", "quality",
        cost == null ? "UNKNOWN" : evidence.usage().quality().name()).increment();
    if (cost != null) {
      registry.counter("llm.gateway.economy.physical.calculated.usd").increment(cost.doubleValue());
    }
  }

  /** @param result resultado técnico sin identidades */
  public void authorization(boolean result) {
    registry.counter("llm.gateway.economy.authorization", "result", result ? "NEW" : "REPLAY").increment();
  }

  /** @param failed indica fallo de persistencia */
  public void persistence(boolean failed) {
    registry.counter("llm.gateway.economy.persistence", "result", failed ? "FAILED" : "OK").increment();
  }
}

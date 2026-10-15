package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** Métricas diagnósticas, independientes de la liquidación monetaria. */
@Component
public final class EconomicTelemetry {
  /** Registro con etiquetas de cardinalidad acotada. */
  private final MeterRegistry registry;

  /** Comandos internos sin identidades de cardinalidad abierta. */
  public enum Command {
    /** Reserva lógica. */
    RESERVE,
    /** Autorización protegida. */
    AUTHORIZE,
    /** Preparación sin cargo lógico. */
    PREPARE,
    /** Confirmación lógica. */
    CONFIRM
  }

  /** @param command frontera que rechazó la operación
   * @param reason causa normalizada, sin datos de usuario */
  public void rejection(Command command, EconomicFailure.Reason reason) {
    registry.counter("llm.gateway.economy.rejections", "command", command.name(), "reason", reason.name()).increment();
  }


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

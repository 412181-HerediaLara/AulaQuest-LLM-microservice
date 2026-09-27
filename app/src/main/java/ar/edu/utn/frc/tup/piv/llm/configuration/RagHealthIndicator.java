package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagCapabilityPort;
import java.util.Locale;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/** Estado de RAG en {@code /actuator/health/rag}. Siempre UP: RAG deshabilitado
 * es un modo degradado previsto, no una falla, y no debe sacar al servicio de
 * Eureka. El detalle dice si está habilitado, el modo y el motivo. */
@Component
public class RagHealthIndicator implements HealthIndicator {
  /** Disponibilidad de la búsqueda vectorial. */
  private final RagCapabilityPort capability;

  /** @param capabilityParam disponibilidad de la búsqueda vectorial */
  public RagHealthIndicator(RagCapabilityPort capabilityParam) {
    this.capability = capabilityParam;
  }

  /** @return UP con {@code enabled}, {@code mode} y, si está apagado,
   *     {@code reason} */
  @Override
  public Health health() {
    Health.Builder health =
        Health.up()
            .withDetail("enabled", capability.enabled())
            .withDetail("mode", capability.mode().name().toLowerCase(Locale.ROOT));
    if (!capability.enabled()) {
      health.withDetail("reason", capability.reason());
    }
    return health.build();
  }
}

package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationBreakerStatePort;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Disponibilidad y estado de los proveedores según el breaker del AI Gateway,
 * el único (MOD-H08). Alimenta al Round Robin, al panel y a la métrica
 * llm.moderation.breaker.state. Solo lee: nunca pide permiso, así que no
 * gasta las llamadas de prueba de HALF_OPEN. Sin breaker figura disponible. */
@Component
@ConditionalOnProperty(prefix = "llm.moderation", name = "via-gateway",
    havingValue = "true")
public class GatewayModerationAvailability
    implements ModerationAvailabilityPort, ModerationBreakerStatePort {

  /** Valor de la métrica para un estado de breaker no previsto. */
  private static final int UNKNOWN_STATE_RANK = 3;
  /** Gateway, de donde sale el estado de cada breaker. */
  private final GatewayExecutor executor;

  /** @param executorParam gateway
   * @param meterRegistry registro de métricas, o null (pruebas) */
  @Autowired
  public GatewayModerationAvailability(
      GatewayExecutor executorParam, @Autowired(required = false) MeterRegistry meterRegistry) {
    this.executor = executorParam;
    if (meterRegistry != null) {
      for (String provider : ModerationGatewayProviders.knownProviders()) {
        meterRegistry.gauge(
            "llm.moderation.breaker.state",
            Tags.of("provider", provider),
            this,
            self -> stateRank(self.state(provider)));
      }
    }
  }

  /** No pensado para extensión.
   * @param provider id del proveedor de moderación
   * @return false solo si su breaker está abierto y sin espera vencida */
  @Override
  public boolean isAvailable(String provider) {
    return available(state(provider));
  }

  /** Disponibilidad para la cola de re-moderación, que tiene su propio breaker.
   * @return disponibilidad según el breaker de la cola de cada proveedor */
  public ModerationAvailabilityPort queue() {
    return provider -> available(stateOfKey(
        ModerationGatewayProviders.keyOf(provider, ModelFunction.SOCIAL_MODERATION_QUEUE)));
  }

  private static boolean available(CircuitBreaker.State state) {
    return state == CircuitBreaker.State.CLOSED || state == CircuitBreaker.State.HALF_OPEN;
  }

  /** No pensado para extensión.
   * @param provider id del proveedor de moderación
   * @return su estado; abierto con la espera vencida figura HALF_OPEN porque la
   *     próxima llamada ya prueba al proveedor */
  @Override
  public String breakerState(String provider) {
    return state(provider).name();
  }

  private CircuitBreaker.State state(String provider) {
    return stateOfKey(ModerationGatewayProviders.keyOf(provider));
  }

  private CircuitBreaker.State stateOfKey(String key) {
    return executor.breakerState(key).orElse(CircuitBreaker.State.CLOSED);
  }

  /** @param state estado del breaker
   * @return 0 CLOSED, 1 HALF_OPEN, 2 OPEN, 3 otro */
  private static int stateRank(CircuitBreaker.State state) {
    return switch (state) {
      case CLOSED -> 0;
      case HALF_OPEN -> 1;
      case OPEN -> 2;
      default -> UNKNOWN_STATE_RANK;
    };
  }
}

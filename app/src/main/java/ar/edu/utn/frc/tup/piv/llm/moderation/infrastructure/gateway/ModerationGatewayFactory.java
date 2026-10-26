package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Envuelve los clasificadores de moderación en el AI Gateway (MOD-H08). Solo
 * existe con {@code llm.moderation.via-gateway=true}: apagado, la moderación
 * conserva su camino anterior. */
@Component
@ConditionalOnProperty(prefix = "llm.moderation", name = "via-gateway", havingValue = "true")
public class ModerationGatewayFactory {

  /** Punto único de paso a los proveedores de IA. */
  private final GatewayExecutor executor;
  /** Disponibilidad según el breaker del gateway. */
  private final GatewayModerationAvailability gatewayAvailability;
  /** Timeout general en vivo cuando el proveedor no tiene uno propio. */
  private final Duration defaultTimeout;
  /** Timeout de las llamadas en lote. */
  private final Duration batchTimeout;

  /** @param executorParam gateway
   * @param availabilityParam disponibilidad según el breaker del gateway
   * @param defaultTimeoutMs timeout general en vivo, en ms
   * @param batchTimeoutMs timeout de las llamadas en lote, en ms */
  public ModerationGatewayFactory(
      GatewayExecutor executorParam,
      GatewayModerationAvailability availabilityParam,
      @Value("${llm.moderation.resilience.call-timeout-ms:300}") long defaultTimeoutMs,
      @Value("${llm.moderation.gateway.batch-timeout-ms:10000}") long batchTimeoutMs) {
    this.executor = executorParam;
    this.gatewayAvailability = availabilityParam;
    this.defaultTimeout = Duration.ofMillis(Math.max(1, defaultTimeoutMs));
    this.batchTimeout = Duration.ofMillis(Math.max(1, batchTimeoutMs));
  }

  /** @return disponibilidad de los proveedores según el breaker del gateway */
  public GatewayModerationAvailability availability() {
    return gatewayAvailability;
  }

  /** @return disponibilidad según el breaker propio de la cola */
  public ModerationAvailabilityPort queueAvailability() {
    return gatewayAvailability.queue();
  }

  /** Para el router en vivo y el de la cola.
   * @param classifier clasificador real
   * @param timeoutMs timeout propio en ms, o null para el general
   * @return el clasificador dentro del gateway, como SOCIAL_MODERATION */
  public ModerationClassifierPort live(ModerationClassifierPort classifier, Long timeoutMs) {
    Duration timeout = timeoutMs != null ? Duration.ofMillis(Math.max(1, timeoutMs)) : defaultTimeout;
    return new GatewayModerationClassifier(
        classifier, executor, ModelFunction.SOCIAL_MODERATION, timeout);
  }

  /** Para la cola de re-moderación (presupuesto y breaker propios).
   * @param classifier clasificador real
   * @param timeoutMs timeout de cada proveedor en la cola, en ms
   * @return el clasificador dentro del gateway, como SOCIAL_MODERATION_QUEUE */
  public ModerationClassifierPort queue(ModerationClassifierPort classifier, long timeoutMs) {
    return new GatewayModerationClassifier(
        classifier,
        executor,
        ModelFunction.SOCIAL_MODERATION_QUEUE,
        Duration.ofMillis(Math.max(1, timeoutMs)));
  }

  /** Para calibración, vista previa y grabación del corpus.
   * @param classifier clasificador real
   * @return el clasificador dentro del gateway, como SOCIAL_MODERATION_BATCH */
  public ModerationClassifierPort batch(ModerationClassifierPort classifier) {
    return new GatewayModerationClassifier(
        classifier, executor, ModelFunction.SOCIAL_MODERATION_BATCH, batchTimeout);
  }
}

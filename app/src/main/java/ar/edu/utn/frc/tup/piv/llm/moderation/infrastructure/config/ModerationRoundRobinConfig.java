package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationClassifierCandidate;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.BreakerWrappedClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.ModerationProviderResilience;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** Arma el router (H04-03) con los clasificadores disponibles, cada uno
 * envuelto en su breaker (H04-04), en el orden y modo de
 * llm.moderation.routing (H05-05). El id de proveedor es el que reporta el
 * adapter, para que coincida con las claves de severidad y de breaker. */
@Configuration
public class ModerationRoundRobinConfig {

  /** Router de las decisiones en vivo (chat espera la respuesta). No pensado
   * para extensión.
   * @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo, orden y timeouts por proveedor
   * @return router en el modo configurado */
  @Bean
  @Primary
  public RoundRobinModerationRouter moderationRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationProviderResilience resilience,
      ModerationRoutingProperties routing) {
    return router(classifiers, resilience, routing, routing.getCallTimeoutMs()::get);
  }

  /** Router de la cola: nadie espera, así que da más tiempo por proveedor.
   * @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo y orden de los proveedores
   * @param workerTimeoutMs timeout por proveedor para la cola, en ms
   * @return router para los reintentos de la cola */
  @Bean
  public RoundRobinModerationRouter moderationWorkerRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationProviderResilience resilience,
      ModerationRoutingProperties routing,
      @Value("${llm.moderation.queue.call-timeout-ms:5000}") long workerTimeoutMs) {
    return router(classifiers, resilience, routing, provider -> workerTimeoutMs);
  }

  /** @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo y orden de los proveedores
   * @param timeouts timeout propio por id de proveedor (null: el general)
   * @return router con los candidatos en orden de prioridad */
  private static RoundRobinModerationRouter router(
      List<ModerationClassifierPort> classifiers,
      ModerationProviderResilience resilience,
      ModerationRoutingProperties routing,
      Function<String, Long> timeouts) {
    List<String> order = routing.getOrder();
    List<ModerationClassifierCandidate> candidates =
        classifiers.stream()
            .sorted(Comparator.comparingInt(c -> rank(order, c.providerId())))
            .map(c -> candidate(c, resilience, timeouts.apply(c.providerId())))
            .toList();
    return new RoundRobinModerationRouter(
        candidates,
        resilience,
        RoundRobinModerationRouter.DEFAULT_MAX_ATTEMPTS,
        routing.getMode());
  }

  /** Router por turnos y con el timeout general, en el orden recibido (H04-03).
   * No pensado para extensión.
   * @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @return router Round Robin */
  public RoundRobinModerationRouter moderationRouter(
      List<ModerationClassifierPort> classifiers, ModerationProviderResilience resilience) {
    ModerationRoutingProperties roundRobin = new ModerationRoutingProperties();
    roundRobin.setMode(ModerationRoutingMode.ROUND_ROBIN);
    roundRobin.setOrder(List.of());
    return router(classifiers, resilience, roundRobin, provider -> null);
  }

  /** @param order ids en orden de prioridad
   * @param provider id del proveedor
   * @return su posición; el que no está va al final */
  private static int rank(List<String> order, String provider) {
    int index = order.indexOf(provider);
    return index >= 0 ? index : order.size();
  }

  /** @param classifier clasificador real
   * @param resilience breakers y timeouts por proveedor
   * @param timeoutMs timeout propio en ms, o null para el general
   * @return candidato envuelto en su breaker */
  private static ModerationClassifierCandidate candidate(
      ModerationClassifierPort classifier, ModerationProviderResilience resilience, Long timeoutMs) {
    Duration timeout = timeoutMs != null ? Duration.ofMillis(timeoutMs) : null;
    return new ModerationClassifierCandidate(
        classifier.providerId(),
        new BreakerWrappedClassifier(classifier.providerId(), classifier, resilience, timeout));
  }
}

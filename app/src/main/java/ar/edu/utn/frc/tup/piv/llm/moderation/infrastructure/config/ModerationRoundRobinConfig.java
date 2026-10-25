package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationClassifierCandidate;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ReplayClassifiers;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.ModerationGatewayFactory;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.BreakerWrappedClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.ModerationProviderResilience;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** Arma el router (H04-03) con los clasificadores disponibles, en el orden y
 * modo de llm.moderation.routing (H05-05). Con via-gateway=true corren dentro
 * del AI Gateway (MOD-H08) y el breaker es el del gateway; si no, cada uno
 * lleva el suyo (H04-04). Con el perfil moderacion-fake los routers usan los
 * grabados, que nunca pasan por el gateway. */
@Configuration
public class ModerationRoundRobinConfig {

  /** Prefijo de las propiedades de moderación. */
  static final String PREFIX = "llm.moderation";
  /** Propiedad que manda los clasificadores por el AI Gateway. */
  static final String FLAG = "via-gateway";

  /** Política con la que el router traduce cada respuesta a severidad. */
  private final SeverityClassifier severity;

  /** @param severityParam política de severidad vigente */
  public ModerationRoundRobinConfig(SeverityClassifier severityParam) {
    this.severity = severityParam;
  }

  /** Router en vivo (chat espera la respuesta). No pensado para extensión.
   * @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo, orden y timeouts por proveedor
   * @param replay clasificadores grabados (perfil moderacion-fake)
   * @return router en el modo configurado */
  @Bean
  @Primary
  @ConditionalOnProperty(
      prefix = PREFIX, name = FLAG, havingValue = "false", matchIfMissing = true)
  public RoundRobinModerationRouter moderationRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationProviderResilience resilience,
      ModerationRoutingProperties routing,
      ObjectProvider<ReplayClassifiers> replay) {
    return moderationRouter(classifiersOf(classifiers, replay), resilience, routing);
  }

  /** Router en el modo configurado, con los clasificadores recibidos.
   * No pensado para extensión.
   * @param classifiers clasificadores a usar
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo, orden y timeouts por proveedor
   * @return router en el modo configurado */
  public RoundRobinModerationRouter moderationRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationProviderResilience resilience,
      ModerationRoutingProperties routing) {
    return router(classifiers, resilience, routing, routing.getCallTimeoutMs()::get);
  }

  /** @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo y orden de los proveedores
   * @param workerTimeoutMs timeout por proveedor para la cola, en ms
   * @param replay clasificadores grabados (perfil moderacion-fake)
   * @return router de la cola (más tiempo por proveedor; grabados con perfil) */
  @Bean
  @ConditionalOnProperty(
      prefix = PREFIX, name = FLAG, havingValue = "false", matchIfMissing = true)
  public RoundRobinModerationRouter moderationWorkerRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationProviderResilience resilience,
      ModerationRoutingProperties routing,
      @Value("${llm.moderation.queue.call-timeout-ms:5000}") long workerTimeoutMs,
      ObjectProvider<ReplayClassifiers> replay) {
    return moderationWorkerRouter(
        classifiersOf(classifiers, replay), resilience, routing, workerTimeoutMs);
  }

  /** Router de la cola con los clasificadores recibidos. No pensado para extensión.
   * @param classifiers clasificadores a usar
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo y orden de los proveedores
   * @param workerTimeoutMs timeout por proveedor para la cola, en ms
   * @return router para los reintentos de la cola */
  public RoundRobinModerationRouter moderationWorkerRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationProviderResilience resilience,
      ModerationRoutingProperties routing,
      long workerTimeoutMs) {
    return router(classifiers, resilience, routing, provider -> workerTimeoutMs);
  }

  /** @param source clasificadores vigentes: la asignación o la configuración
   * @param gateway envoltura en el gateway y su disponibilidad
   * @param routing modo y timeouts
   * @param replay grabados (perfil moderacion-fake)
   * @return router en el modo configurado, que sigue a la asignación vigente */
  @Bean(name = "moderationRouter")
  @Primary
  @ConditionalOnProperty(prefix = PREFIX, name = FLAG, havingValue = "true")
  public RoundRobinModerationRouter assignedModerationRouter(
      ModerationClassifierSource source,
      ModerationGatewayFactory gateway,
      ModerationRoutingProperties routing,
      ObjectProvider<ReplayClassifiers> replay) {
    return gatewayRouter(source, replay.getIfAvailable(), gateway.availability(), routing,
        c -> gateway.live(c, routing.getCallTimeoutMs().get(c.providerId())));
  }

  /** @param source clasificadores vigentes: la asignación o la configuración
   * @param gateway envoltura en el gateway y su disponibilidad
   * @param routing modo
   * @param workerTimeoutMs timeout por proveedor, en ms
   * @param replay grabados (perfil moderacion-fake)
   * @return router de la cola, que sigue a la asignación vigente */
  @Bean(name = "moderationWorkerRouter")
  @ConditionalOnProperty(prefix = PREFIX, name = FLAG, havingValue = "true")
  public RoundRobinModerationRouter assignedModerationWorkerRouter(
      ModerationClassifierSource source,
      ModerationGatewayFactory gateway,
      ModerationRoutingProperties routing,
      @Value("${llm.moderation.queue.call-timeout-ms:5000}") long workerTimeoutMs,
      ObjectProvider<ReplayClassifiers> replay) {
    return gatewayRouter(source, replay.getIfAvailable(), gateway.queueAvailability(), routing,
        c -> gateway.queue(c, workerTimeoutMs));
  }

  /** @param classifiers clasificadores fijos, en el orden configurado
   * @param gateway envoltura en el gateway y su disponibilidad
   * @param routing modo, orden y timeouts
   * @param replay grabados (perfil moderacion-fake)
   * @return router en vivo dentro del gateway */
  public RoundRobinModerationRouter gatewayModerationRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationGatewayFactory gateway,
      ModerationRoutingProperties routing,
      ObjectProvider<ReplayClassifiers> replay) {
    return assignedModerationRouter(
        ModerationClassifierSource.fixed(classifiers, routing), gateway, routing, replay);
  }

  /** @param classifiers clasificadores fijos, en el orden configurado
   * @param gateway envoltura en el gateway y su disponibilidad
   * @param routing modo y orden
   * @param workerTimeoutMs timeout por proveedor, en ms
   * @param replay grabados (perfil moderacion-fake)
   * @return router de la cola dentro del gateway */
  public RoundRobinModerationRouter gatewayModerationWorkerRouter(
      List<ModerationClassifierPort> classifiers,
      ModerationGatewayFactory gateway,
      ModerationRoutingProperties routing,
      long workerTimeoutMs,
      ObjectProvider<ReplayClassifiers> replay) {
    return assignedModerationWorkerRouter(
        ModerationClassifierSource.fixed(classifiers, routing), gateway, routing, workerTimeoutMs, replay);
  }

  /** @param source clasificadores vigentes
   * @param recorded grabados (moderacion-fake), fijos y sin gateway; o null
   * @param availability disponibilidad por proveedor
   * @param routing modo de ruteo
   * @param wrap cómo se corre un clasificador real en el gateway
   * @return router con los candidatos en orden de prioridad */
  private RoundRobinModerationRouter gatewayRouter(
      ModerationClassifierSource source,
      ReplayClassifiers recorded,
      ModerationAvailabilityPort availability,
      ModerationRoutingProperties routing,
      UnaryOperator<ModerationClassifierPort> wrap) {
    if (recorded != null) {
      List<ModerationClassifierCandidate> candidates =
          ModerationClassifierSource.fixed(recorded.all(), routing).ordered().stream()
              .map(c -> new ModerationClassifierCandidate(c.providerId(), c))
              .toList();
      return new RoundRobinModerationRouter(candidates, availability, severity,
          RoundRobinModerationRouter.DEFAULT_MAX_ATTEMPTS, routing.getMode());
    }
    return RoundRobinModerationRouter.fromSource(
        new WrappedCandidates(source::ordered, wrap),
        availability,
        severity,
        RoundRobinModerationRouter.DEFAULT_MAX_ATTEMPTS,
        routing.getMode()).diagnosedBy(
            ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.ModerationFailureDiagnosis::of);
  }

  /** @param registered clasificadores reales registrados
   * @param replay clasificadores grabados (perfil moderacion-fake)
   * @return los grabados si el perfil está activo, si no los reales */
  private static List<ModerationClassifierPort> classifiersOf(
      List<ModerationClassifierPort> registered, ObjectProvider<ReplayClassifiers> replay) {
    ReplayClassifiers recorded = replay.getIfAvailable();
    return recorded == null ? registered : recorded.all();
  }

  /** @param classifiers clasificadores registrados
   * @param resilience breakers y timeouts por proveedor
   * @param routing modo y orden de los proveedores
   * @param timeouts timeout propio por id de proveedor (null: el general)
   * @return router con los candidatos en orden de prioridad */
  private RoundRobinModerationRouter router(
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
        severity,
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

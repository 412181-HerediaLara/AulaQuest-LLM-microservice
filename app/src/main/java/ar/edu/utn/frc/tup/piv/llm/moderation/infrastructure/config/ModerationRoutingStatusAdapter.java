package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingStatus;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationBreakerStatePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRoutingStatusPort;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Arma la foto del ruteo con lo mismo que usa el router: los clasificadores
 * vigentes (la asignación de la moderación social, o si no hay los de la
 * configuración con el orden de {@code llm.moderation.routing.order}), el modo
 * y el estado de cada breaker. Primero van los del orden; los registrados que
 * no figuran en él, al final. */
@Component
public class ModerationRoutingStatusAdapter implements ModerationRoutingStatusPort {

  /** Clasificadores vigentes y su orden. */
  private final ModerationClassifierSource classifiers;
  /** Modo, orden y timeout por proveedor. */
  private final ModerationRoutingProperties routing;
  /** Estado de los breakers, sin consumir permisos. */
  private final ModerationBreakerStatePort breakers;

  /** @param classifiersParam clasificadores registrados
   * @param routingParam modo, orden y timeouts del ruteo
   * @param breakersParam estado de los breakers */
  public ModerationRoutingStatusAdapter(ObjectProvider<ModerationClassifierPort> classifiersParam,
      ModerationRoutingProperties routingParam, ModerationBreakerStatePort breakersParam) {
    this(ModerationClassifierSource.fixed(classifiersParam.stream().toList(), routingParam),
        routingParam, breakersParam);
  }

  /** @param classifiersParam clasificadores vigentes (asignación o config.)
   * @param routingParam modo y timeouts del ruteo
   * @param breakersParam estado de los breakers */
  @Autowired
  public ModerationRoutingStatusAdapter(ModerationClassifierSource classifiersParam,
      ModerationRoutingProperties routingParam, ModerationBreakerStatePort breakersParam) {
    this.classifiers = classifiersParam;
    this.routing = routingParam;
    this.breakers = breakersParam;
  }

  /** No pensado para extensión.
   * @return modo y proveedores en el orden del ruteo */
  @Override
  public ModerationRoutingStatus status() {
    Map<String, ModerationClassifierPort> registered = new LinkedHashMap<>();
    classifiers.ordered().forEach(c -> registered.putIfAbsent(c.providerId(), c));
    List<String> order = classifiers.order();
    List<String> ids = new ArrayList<>(order);
    registered.keySet().stream().filter(id -> !order.contains(id)).forEach(ids::add);
    ModerationRoutingMode mode = routing.getMode();
    String first = ids.stream().filter(registered::containsKey).findFirst().orElse(null);
    List<ModerationRoutingStatus.Provider> providers = ids.stream()
        .map(id -> provider(id, registered.get(id), order, mode, first))
        .toList();
    return new ModerationRoutingStatus(mode, providers);
  }

  private ModerationRoutingStatus.Provider provider(String id, ModerationClassifierPort classifier,
      List<String> order, ModerationRoutingMode mode, String first) {
    boolean isRegistered = classifier != null;
    String model = isRegistered
        ? classifier.config().map(ProviderConfig::model).orElse(null) : null;
    int index = order.indexOf(id);
    boolean deciding = isRegistered
        && (mode == ModerationRoutingMode.ROUND_ROBIN || id.equals(first));
    return new ModerationRoutingStatus.Provider(id, model, index >= 0 ? index + 1 : null,
        new ModerationRoutingStatus.State(deciding, isRegistered, breakers.breakerState(id),
            routing.getCallTimeoutMs().get(id)));
  }
}

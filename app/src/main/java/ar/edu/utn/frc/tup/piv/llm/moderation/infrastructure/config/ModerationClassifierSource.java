package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.AssignedModerationClassifiers;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Qué clasificadores rigen la moderación social y en qué orden: los de la
 * asignación global si existe (el principal primero), si no los registrados
 * por {@code llm.moderation.classifiers} en el orden de
 * {@code llm.moderation.routing.order}. La usan el router en vivo, el de la
 * cola, los lotes y la tarjeta "Moderador del chat", así todos ven lo mismo. */
@Component
public class ModerationClassifierSource {

  /** Clasificadores registrados por configuración. */
  private final Supplier<List<ModerationClassifierPort>> registered;
  /** Orden y modo de la configuración. */
  private final ModerationRoutingProperties routing;
  /** Clasificadores de la asignación; vacío si no hay. */
  private final Supplier<Optional<List<ModerationClassifierPort>>> assigned;
  /** Registrados ya ordenados; no cambian después de arrancar. */
  private volatile List<ModerationClassifierPort> sortedRegistered;
  /** Si el respaldo del chat puede usar los que cobran con la key de plataforma. */
  private boolean platformKeyFallback = true;

  /** @param registeredParam clasificadores registrados por configuración
   * @param routingParam modo, orden y timeouts del ruteo
   * @param assignedParam clasificadores asignados (solo con el AI Gateway) */
  @Autowired
  public ModerationClassifierSource(
      ObjectProvider<ModerationClassifierPort> registeredParam,
      ModerationRoutingProperties routingParam,
      ObjectProvider<AssignedModerationClassifiers> assignedParam) {
    this(() -> registeredParam.stream().toList(), routingParam, () -> Optional
        .ofNullable(assignedParam.getIfAvailable())
        .flatMap(AssignedModerationClassifiers::current));
    // P1: con la asignación por organización, el respaldo del chat no usa los
    // clasificadores que cobran con la key de plataforma del entorno: una
    // organización sin keys propias modera solo con los gratuitos
    // (onnx-toxicity). Sin el AI Gateway no hay asignación y rigen todos.
    this.platformKeyFallback = assignedParam.getIfAvailable() == null;
  }

  private ModerationClassifierSource(
      Supplier<List<ModerationClassifierPort>> registeredParam,
      ModerationRoutingProperties routingParam,
      Supplier<Optional<List<ModerationClassifierPort>>> assignedParam) {
    this.registered = registeredParam;
    this.routing = routingParam;
    this.assigned = assignedParam;
  }

  /** @param classifiers clasificadores fijos, sin asignación
   * @param routing modo y orden de la configuración
   * @return fuente que siempre ofrece esos clasificadores */
  public static ModerationClassifierSource fixed(
      List<ModerationClassifierPort> classifiers, ModerationRoutingProperties routing) {
    List<ModerationClassifierPort> copy = List.copyOf(classifiers);
    return new ModerationClassifierSource(() -> copy, routing, Optional::empty);
  }

  /** @param registered clasificadores registrados por configuración
   * @param routing modo y orden de la configuración
   * @param assigned clasificadores asignados vigentes; vacío si no hay
   * @return fuente que prefiere la asignación */
  public static ModerationClassifierSource of(
      List<ModerationClassifierPort> registered, ModerationRoutingProperties routing,
      Supplier<Optional<List<ModerationClassifierPort>>> assigned) {
    List<ModerationClassifierPort> copy = List.copyOf(registered);
    return new ModerationClassifierSource(() -> copy, routing, assigned);
  }

  /** La misma lista (misma instancia) mientras no cambie la asignación, para
   * que quien la envuelve pueda reutilizar el resultado. No pensado para
   * extensión.
   * @return los clasificadores vigentes, en orden de prioridad */
  public List<ModerationClassifierPort> ordered() {
    return assigned.get().orElseGet(this::fallbackInOrder);
  }

  /** Para administrar y calibrar la política: incluye los que el respaldo del
   * chat deja afuera por P1. No pensado para extensión.
   * @return los asignados, o todos los registrados en orden de prioridad */
  public List<ModerationClassifierPort> all() {
    return assigned.get().orElseGet(this::registeredInOrder);
  }

  private List<ModerationClassifierPort> fallbackInOrder() {
    List<ModerationClassifierPort> sorted = registeredInOrder();
    return platformKeyFallback ? sorted
        : sorted.stream().filter(classifier -> !paidWithPlatformKey(classifier)).toList();
  }

  /** No pensado para extensión.
   * @return ids de proveedor en orden de prioridad: los asignados, o el orden
   *     configurado si no hay asignación */
  public List<String> order() {
    return assigned.get()
        .map(list -> list.stream().map(ModerationClassifierPort::providerId).toList())
        .orElseGet(routing::getOrder);
  }

  private List<ModerationClassifierPort> registeredInOrder() {
    List<ModerationClassifierPort> sorted = sortedRegistered;
    if (sorted == null) {
      List<String> configured = routing.getOrder();
      sorted = registered.get().stream()
          .sorted(Comparator.comparingInt(c -> rank(configured, c.providerId())))
          .toList();
      sortedRegistered = sorted;
    }
    return sorted;
  }

  private static boolean paidWithPlatformKey(ModerationClassifierPort classifier) {
    return classifier instanceof GroqSafeguardAdapter || classifier instanceof OpenAiModerationAdapter;
  }

  private static int rank(List<String> order, String provider) {
    int index = order.indexOf(provider);
    return index >= 0 ? index : order.size();
  }
}

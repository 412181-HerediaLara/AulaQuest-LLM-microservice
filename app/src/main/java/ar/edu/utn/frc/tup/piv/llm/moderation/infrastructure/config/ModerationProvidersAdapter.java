package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Los proveedores de moderación según el ruteo configurado (MOD-H10b): el
 * mismo orden y modo que usa el router. */
@Component
public class ModerationProvidersAdapter implements ModerationProvidersPort {

  /** Clasificadores registrados, en el orden del ruteo. */
  private final List<ModerationClassifierPort> ordered;
  /** Modo de ruteo. */
  private final ModerationRoutingMode mode;

  /** @param classifiers clasificadores registrados
   * @param routing modo y orden de ruteo */
  public ModerationProvidersAdapter(
      ObjectProvider<ModerationClassifierPort> classifiers, ModerationRoutingProperties routing) {
    List<String> order = routing.getOrder();
    this.ordered = classifiers.stream()
        .sorted(Comparator.comparingInt(c -> rank(order, c.providerId())))
        .toList();
    this.mode = routing.getMode();
  }

  /** Los que dicen con qué responden. No pensado para extensión.
   * @return los proveedores cuyas respuestas se guardan, en el orden del ruteo */
  @Override
  public List<ModerationClassifierPort> cacheable() {
    return ordered.stream().filter(c -> c.config().isPresent()).toList();
  }

  /** Los que deciden. No pensado para extensión.
   * @return con PRIORITY el primero del ruteo, si se puede examinar; con
   *     ROUND_ROBIN todos los que se pueden examinar */
  @Override
  public List<String> deciding() {
    if (mode == ModerationRoutingMode.PRIORITY) {
      return ordered.stream().limit(1).filter(c -> c.config().isPresent())
          .map(ModerationClassifierPort::providerId).toList();
    }
    return cacheable().stream().map(ModerationClassifierPort::providerId).toList();
  }

  private static int rank(List<String> order, String provider) {
    int index = order.indexOf(provider);
    return index >= 0 ? index : order.size();
  }
}

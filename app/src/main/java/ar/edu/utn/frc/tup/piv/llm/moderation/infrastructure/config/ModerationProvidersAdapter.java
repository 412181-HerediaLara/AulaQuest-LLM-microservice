package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.ModerationGatewayFactory;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Los proveedores de moderación según el ruteo vigente (MOD-H10b): los
 * mismos y en el mismo orden y modo que usa el router (la asignación de la
 * moderación social si existe, si no la configuración). */
@Component
public class ModerationProvidersAdapter implements ModerationProvidersPort {

  /** Clasificadores vigentes, en el orden del ruteo. */
  private final ModerationClassifierSource source;
  /** Modo de ruteo. */
  private final ModerationRoutingMode mode;
  /** Envoltura en el AI Gateway, o null si está apagado. */
  private final ModerationGatewayFactory gateway;

  /** Sin el AI Gateway: los clasificadores se llaman directo.
   * @param classifiers clasificadores registrados
   * @param routing modo y orden de ruteo */
  public ModerationProvidersAdapter(
      ObjectProvider<ModerationClassifierPort> classifiers, ModerationRoutingProperties routing) {
    this(classifiers, routing, null);
  }

  /** @param classifiers clasificadores registrados, sin asignación
   * @param routing modo y orden de ruteo
   * @param gatewayParam envoltura en el AI Gateway (MOD-H08), o null si está apagado */
  public ModerationProvidersAdapter(
      ObjectProvider<ModerationClassifierPort> classifiers,
      ModerationRoutingProperties routing,
      ModerationGatewayFactory gatewayParam) {
    this(ModerationClassifierSource.fixed(classifiers.stream().toList(), routing), routing, gatewayParam);
  }

  /** @param sourceParam clasificadores vigentes: la asignación o la configuración
   * @param routing modo de ruteo
   * @param gatewayParam envoltura en el AI Gateway (MOD-H08), o null si está
   *     apagado: calibración, vista previa y grabación del corpus pasan como
   *     lote. Solo se envuelven los proveedores reales; los falsos de demo no
   *     gastan presupuesto ni ensucian el registro de uso */
  @Autowired
  public ModerationProvidersAdapter(
      ModerationClassifierSource sourceParam,
      ModerationRoutingProperties routing,
      @Autowired(required = false) ModerationGatewayFactory gatewayParam) {
    this.source = sourceParam;
    this.mode = routing.getMode();
    this.gateway = gatewayParam;
  }

  /** Los que dicen con qué responden. No pensado para extensión.
   * @return los proveedores cuyas respuestas se guardan, en el orden del ruteo */
  @Override
  public List<ModerationClassifierPort> cacheable() {
    return ordered().stream().filter(c -> c.config().isPresent()).toList();
  }

  /** Los que deciden. No pensado para extensión.
   * @return con PRIORITY el primero del ruteo, si se puede examinar; con
   *     ROUND_ROBIN todos los que se pueden examinar */
  @Override
  public List<String> deciding() {
    if (mode == ModerationRoutingMode.PRIORITY) {
      return ordered().stream().limit(1).filter(c -> c.config().isPresent())
          .map(ModerationClassifierPort::providerId).toList();
    }
    return cacheable().stream().map(ModerationClassifierPort::providerId).toList();
  }

  private List<ModerationClassifierPort> ordered() {
    return source.ordered().stream()
        .map(c -> gateway == null || !(c instanceof MeteredClassifier) ? c : gateway.batch(c))
        .toList();
  }
}

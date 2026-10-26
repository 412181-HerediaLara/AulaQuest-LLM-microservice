package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingStatus;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRoutingStatusPort;
import org.springframework.stereotype.Service;

/** Consulta de solo lectura de los proveedores de la moderación del chat, para
 * la tarjeta "Moderador del chat" de Modelos por función. Sus modelos no se
 * asignan desde la UI. */
@Service
public class ModerationProvidersStatusService {

  /** Estado del ruteo. */
  private final ModerationRoutingStatusPort routing;

  /** @param routingParam estado del ruteo */
  public ModerationProvidersStatusService(ModerationRoutingStatusPort routingParam) {
    this.routing = routingParam;
  }

  /** @return modo, proveedores en orden, modelo y breaker de cada uno */
  public ModerationRoutingStatus status() {
    return routing.status();
  }
}

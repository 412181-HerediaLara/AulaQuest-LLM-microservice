package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingStatus;

/** Estado de solo lectura del ruteo de la moderación del chat. No consume
 * permisos de los breakers ni llama a los proveedores. */
@FunctionalInterface
public interface ModerationRoutingStatusPort {

  /** @return modo, proveedores en orden, modelo y estado de cada breaker */
  ModerationRoutingStatus status();
}

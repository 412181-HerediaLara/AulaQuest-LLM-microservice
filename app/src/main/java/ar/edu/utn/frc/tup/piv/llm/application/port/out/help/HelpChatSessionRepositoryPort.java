package ar.edu.utn.frc.tup.piv.llm.application.port.out.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para sesiones de chat de ayuda.
 */
public interface HelpChatSessionRepositoryPort {

  /**
   * Persiste una nueva sesión de chat de ayuda.
   *
   * @param session entidad de sesión a persistir
   * @return sesión persistida
   */
  HelpChatSession save(HelpChatSession session);

  /**
   * Busca una sesión acotada estrictamente a su organización y usuario propietario.
   *
   * @param id identificador de la sesión
   * @param organizationId organización del usuario
   * @param userId usuario autenticado
   * @return sesión si coincide exactamente
   */
  Optional<HelpChatSession> findByIdAndOrganizationAndUser(UUID id, UUID organizationId, UUID userId);

  /**
   * Actualiza la fecha de última actividad y el nuevo instante de vencimiento.
   *
   * @param id identificador de la sesión
   * @param lastActivityAt instante de actividad
   * @param expiresAt nuevo instante de vencimiento
   * @param lastFeatureNumber última funcionalidad, o null
   */
  void updateActivity(UUID id, Instant lastActivityAt, Instant expiresAt, String lastFeatureNumber);

  /**
   * Guarda lo pendiente de la conversación, o lo limpia con null.
   *
   * @param id identificador de la sesión
   * @param options números de funcionalidad ofrecidos al aclarar, separados por coma
   * @param continuation resto de una respuesta larga
   */
  void updatePending(UUID id, String options, String continuation);

  /**
   * Elimina una sesión verificando pertenencia a la organización y usuario.
   *
   * @param id identificador de la sesión
   * @param organizationId organización del usuario
   * @param userId usuario propietario
   * @return cantidad de sesiones eliminadas (1 si existía, 0 en caso contrario)
   */
  int deleteByIdAndOrganizationAndUser(UUID id, UUID organizationId, UUID userId);

  /**
   * Elimina las sesiones con expiración anterior al instante dado.
   *
   * @param now instante de corte
   * @return cantidad de sesiones depuradas
   */
  int deleteExpired(Instant now);
}

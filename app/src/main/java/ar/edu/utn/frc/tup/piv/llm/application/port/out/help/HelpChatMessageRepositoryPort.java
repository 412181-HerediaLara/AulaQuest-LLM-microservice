package ar.edu.utn.frc.tup.piv.llm.application.port.out.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import java.util.List;
import java.util.UUID;

/**
 * Puerto de persistencia para mensajes individuales de una sesión de ayuda.
 */
public interface HelpChatMessageRepositoryPort {

  /**
   * Persiste un mensaje en el historial de la sesión.
   *
   * @param message mensaje a guardar
   * @return mensaje persistido
   */
  HelpChatMessage save(HelpChatMessage message);

  /**
   * Obtiene la cronología completa de mensajes de una sesión en orden ascendente.
   *
   * @param sessionId identificador de la sesión
   * @return lista de mensajes ordenados por fecha de creación
   */
  List<HelpChatMessage> findBySessionIdOrderByCreatedAtAsc(UUID sessionId);

  /**
   * Elimina todos los mensajes pertenecientes a una sesión.
   *
   * @param sessionId identificador de la sesión
   */
  void deleteBySessionId(UUID sessionId);
}

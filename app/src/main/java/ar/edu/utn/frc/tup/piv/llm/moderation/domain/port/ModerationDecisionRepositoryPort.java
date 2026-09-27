package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import java.util.Optional;

/** Puerto de salida de dominio para consulta por message_id y persistencia de
 * auditoría inmutable. */
public interface ModerationDecisionRepositoryPort {

  /** Busca una decisión previa por message_id para control de idempotencia.
   * @param messageId identificador del mensaje evaluado
   * @return la decisión previa, si existe */
  Optional<ModerationDecision> findByMessageId(String messageId);

  /** Persiste el registro de decisión de moderación aplicando la regla de
   * minimización de datos. Si la decisión es ALLOW, messageText debe ser null.
   * @param decision decisión de moderación a auditar
   * @param courseId id de curso/cohorte del mensaje evaluado
   * @param senderRole rol del emisor del mensaje (alumno, docente, etc.)
   * @param messageText texto del mensaje; se persiste solo si no es ALLOW */
  void save(ModerationDecision decision, String courseId, String senderRole, String messageText);
}

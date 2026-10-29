package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import java.util.Optional;
import java.util.UUID;

/** Decisiones de moderación, append-only (H02-02): nada se edita. Un reintento
 * no crea fila ({@link #insertIfAbsent}); la decisión final de un PENDING es
 * otra fila con supersedes_id ({@link #insertSuperseding}); por clave se lee
 * la vigente ({@link #findLatestByKey}). */
public interface ModerationDecisionRepositoryPort {

  /** @param decision new social decision
   * @param courseId original cohort
   * @param senderId original sender
   * @return inserted or winning decision */
  default ModerationDecision insertCandidate(ModerationDecision decision, String courseId, String senderId) {
    return insertIfAbsent(decision, courseId, null, null);
  }

  /** Historical unknown metadata is compatible; known origins must match.
   * @param messageId key
   * @param courseId cohort
   * @param senderId sender
   * @return whether a known origin contradicts this request */
  default boolean originConflicts(String messageId, String courseId, String senderId) {
    return false;
  }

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

  /** Inserta solo si la clave no está decidida (índice único + ON CONFLICT).
   * @param decision decisión a insertar
   * @param courseId id de curso/cohorte del mensaje evaluado
   * @param senderRole rol del emisor del mensaje
   * @param messageText texto del mensaje (E-7: siempre {@code null} en EP-08)
   * @return la decisión insertada, o la existente si la clave ya estaba decidida */
  ModerationDecision insertIfAbsent(
      ModerationDecision decision, String courseId, String senderRole, String messageText);

  /** @param messageId clave del PENDING que la decisión final reemplaza
   * @param decision decisión final
   * @param courseId id de curso/cohorte del mensaje evaluado
   * @param senderRole rol del emisor del mensaje
   * @param messageText texto del mensaje (E-7: siempre {@code null} en EP-08)
   * @return la decisión final insertada, o la vigente si ya existía */
  ModerationDecision insertSuperseding(
      String messageId,
      ModerationDecision decision,
      String courseId,
      String senderRole,
      String messageText);

  /** Reemplaza la decisión vigente de la clave (ej. un veredicto v1.1).
   * @param decision decisión nueva
   * @param courseId id de curso/cohorte del mensaje evaluado
   * @param senderRole rol del emisor del mensaje
   * @param messageText texto del mensaje (E-7: siempre {@code null} en EP-08)
   * @return la decisión nueva, o la vigente si otra ya la reemplazó */
  ModerationDecision replaceLatest(
      ModerationDecision decision, String courseId, String senderRole, String messageText);

  /** @param idempotencyKey clave de idempotencia
   * @return la decisión vigente, si existe */
  Optional<ModerationDecision> findLatestByKey(String idempotencyKey);

  /** Curso del mensaje decidido, del que sale la organización de sus eventos.
   * @param messageId clave de idempotencia del mensaje
   * @return el curso/cohorte guardado con la decisión vigente, si tiene */
  Optional<String> findCourseIdByKey(String messageId);

  /** Busca una decisión por su {@code decision_id} público (el que viaja en la
   * respuesta y en los eventos), por ejemplo el de una reversión de chat.
   * @param decisionId id público de la decisión
   * @return la decisión, si existe */
  Optional<ModerationDecision> findByDecisionId(UUID decisionId);
}

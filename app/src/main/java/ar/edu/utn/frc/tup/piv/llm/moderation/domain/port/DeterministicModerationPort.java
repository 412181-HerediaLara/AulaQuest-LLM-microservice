package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;

/** Puerto de dominio para el motor de moderación determinista orquestado. */
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public interface DeterministicModerationPort {

  /** Evalúa el contenido mediante detectores deterministas con corte temprano
   * primera falla grave.
   * @param messageId identificador del mensaje
   * @param text texto a moderar
   * @param courseId identificador del curso (para umbrales específicos)
   * @return decisión de moderación (ALLOW o BLOCK) */
  ModerationDecision evaluate(String messageId, String text, String courseId);

  /** Sobrecarga sin contexto de curso.
   * @param messageId identificador del mensaje
   * @param text texto a moderar
   * @return decisión de moderación (ALLOW o BLOCK) */
  default ModerationDecision evaluate(String messageId, String text) {
    return evaluate(messageId, text, null);
  }
}

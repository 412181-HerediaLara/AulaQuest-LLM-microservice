package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import java.util.Map;

/** @param messageId id del mensaje a evaluar
 * @param courseId id de curso/cohorte al que pertenece el mensaje
 * @param senderRole rol del emisor del mensaje (alumno, docente, etc.)
 * @param text texto del mensaje a evaluar
 * @param contextFlags flags de contexto adicionales para la evaluación
 * @param senderId id del emisor del mensaje, o {@code null} si no está */
public record ModerationDecisionCommand(
    String messageId,
    String courseId,
    String senderRole,
    String text,
    Map<String, Object> contextFlags,
    String senderId) {
  /** Compatibilidad: emisor sin identificar (mensajes generados por el sistema o
   * agente). */
  public ModerationDecisionCommand(
      String messageIdParam,
      String courseIdParam,
      String senderRoleParam,
      String textParam,
      Map<String, Object> contextFlagsParam) {
    this(messageIdParam, courseIdParam, senderRoleParam, textParam, contextFlagsParam, null);
  }
}

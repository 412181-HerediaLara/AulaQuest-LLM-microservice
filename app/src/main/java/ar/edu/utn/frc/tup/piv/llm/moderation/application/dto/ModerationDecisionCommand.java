package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import java.util.List;
import java.util.Map;

/** @param messageId id del mensaje (idempotency_key en el contrato 1.2)
 * @param courseId id de curso/cohorte al que pertenece el mensaje
 * @param sender rol e id del emisor del mensaje
 * @param text texto que se juzga: el candidato de EP-08 o el mensaje v1.1
 * @param contextFlags flags de contexto adicionales del flujo v1.1
 * @param context mensajes de contexto del candidato (-2, -1, +1 opcional) */
public record ModerationDecisionCommand(
    String messageId,
    String courseId,
    Sender sender,
    String text,
    Map<String, Object> contextFlags,
    List<ContextMessage> context) {

  /** Normaliza el emisor ausente y copia el contexto a una lista inmutable. */
  public ModerationDecisionCommand {
    if (sender == null) {
      sender = new Sender(null, null);
    }
    if (context == null) {
      context = List.of();
    }
    context = List.copyOf(context);
  }

  /** @param role rol del emisor (alumno, docente, etc.)
   * @param id id del emisor, o {@code null} si no se identificó */
  public record Sender(String role, String id) { }

  /** Compatibilidad v1.1: emisor sin identificar (mensajes del sistema).
   * @param messageIdParam id del mensaje a evaluar
   * @param courseIdParam id de curso/cohorte
   * @param senderRoleParam rol del emisor
   * @param textParam texto del mensaje a evaluar
   * @param contextFlagsParam flags de contexto adicionales */
  public ModerationDecisionCommand(
      String messageIdParam,
      String courseIdParam,
      String senderRoleParam,
      String textParam,
      Map<String, Object> contextFlagsParam) {
    this(messageIdParam, courseIdParam, senderRoleParam, textParam, contextFlagsParam, null);
  }

  /** @param messageIdParam id del mensaje a evaluar
   * @param courseIdParam id de curso/cohorte
   * @param senderRoleParam rol del emisor
   * @param textParam texto del mensaje a evaluar
   * @param contextFlagsParam flags de contexto adicionales
   * @param senderIdParam id del emisor del mensaje */
  public ModerationDecisionCommand(
      String messageIdParam,
      String courseIdParam,
      String senderRoleParam,
      String textParam,
      Map<String, Object> contextFlagsParam,
      String senderIdParam) {
    this(
        messageIdParam,
        courseIdParam,
        new Sender(senderRoleParam, senderIdParam),
        textParam,
        contextFlagsParam,
        List.of());
  }

  /** @return rol del emisor */
  public String senderRole() {
    return sender.role();
  }

  /** @return id del emisor, o {@code null} */
  public String senderId() {
    return sender.id();
  }

  /** @return el texto que se juzga (candidato de EP-08) */
  public String candidate() {
    return text;
  }
}

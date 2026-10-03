package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** Solicitud de clasificación de un candidato de moderación (EP-08).
 * @param candidate texto sospechoso que se juzga
 * @param context mensajes de contexto (-2, -1 y +1 opcional)
 * @param courseId id del curso
 * @param senderRole rol del emisor */
public record ClassificationRequest(
    String candidate, List<ContextMessage> context, String courseId, String senderRole) {

  /** Normaliza nulos: textos vacíos y contexto inmutable. */
  public ClassificationRequest {
    if (candidate == null) {
      candidate = "";
    }
    if (context == null) {
      context = List.of();
    }
    context = List.copyOf(context);
    if (courseId == null) {
      courseId = "";
    }
    if (senderRole == null) {
      senderRole = "";
    }
  }
}

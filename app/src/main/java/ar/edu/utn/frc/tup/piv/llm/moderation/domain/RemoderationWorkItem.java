package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** @param id id de la fila de la cola de re-moderación (EP-08, H06-01)
 * @param messageId clave de idempotencia del candidato
 * @param origin curso y emisor del candidato
 * @param candidate texto del candidato; solo mientras espera (E-7)
 * @param context mensajes de contexto (-2, -1 y +1 opcional)
 * @param attempts intentos ya hechos */
public record RemoderationWorkItem(
    long id,
    String messageId,
    Origin origin,
    String candidate,
    List<ContextMessage> context,
    int attempts) {

  /** @param courseId id del curso
   * @param senderId id del emisor */
  public record Origin(String courseId, String senderId) { }

  /** @return id del curso */
  public String courseId() {
    return origin.courseId();
  }

  /** @return id del emisor */
  public String senderId() {
    return origin.senderId();
  }
}

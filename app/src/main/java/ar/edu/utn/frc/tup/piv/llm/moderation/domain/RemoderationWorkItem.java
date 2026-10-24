package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** @param id id de la fila de la cola de re-moderación (EP-08, H06-01)
 * @param messageId clave de idempotencia del candidato
 * @param origin curso y emisor del candidato
 * @param candidate texto del candidato; solo mientras espera (E-7)
 * @param context mensajes de contexto (-2, -1 y +1 opcional)
 * @param attempts intentos ya hechos
 * @param claim ownership y correlación originales */
public record RemoderationWorkItem(
    long id,
    String messageId,
    Origin origin,
    String candidate,
    List<ContextMessage> context,
    int attempts,
    Claim claim) {

  /** Compatibility constructor for callers without durable ownership.
   * @param id row id
   * @param messageId message key
   * @param origin message origin
   * @param candidate candidate
   * @param context surrounding messages
   * @param attempts failed attempts */
  public RemoderationWorkItem(long id, String messageId, Origin origin, String candidate,
      List<ContextMessage> context, int attempts) {
    this(id, messageId, origin, candidate, context, attempts, Claim.NONE);
  }

  /** Durable claim and original correlation.
   * @param token ownership token
   * @param generation fencing generation
   * @param requestId original request
   * @param traceparent original trace */
  public record Claim(java.util.UUID token, long generation, String requestId, String traceparent) {
    /** Historical items carry no invented original context. */
    public static final Claim NONE = new Claim(null, 0L, null, null);
  }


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

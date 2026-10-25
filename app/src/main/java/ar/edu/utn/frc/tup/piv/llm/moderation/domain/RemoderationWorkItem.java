package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** @param id id de la fila de la cola de re-moderación (EP-08, H06-01)
 * @param messageId clave de idempotencia del candidato
 * @param origin curso y emisor del candidato
 * @param candidate texto del candidato; solo mientras espera (E-7)
 * @param context mensajes de contexto (-2, -1 y +1 opcional)
 * @param progress intentos, ownership y correlación */
public record RemoderationWorkItem(
    long id,
    String messageId,
    Origin origin,
    String candidate,
    List<ContextMessage> context,
    Progress progress) {

  /** @param idParam row idParam
   * @param messageIdParam message key
   * @param originParam message originParam
   * @param candidateParam candidateParam
   * @param contextParam surrounding messages
   * @param attemptsParam failed attemptsParam */
  public RemoderationWorkItem(long idParam, String messageIdParam, Origin originParam, String candidateParam,
      List<ContextMessage> contextParam, int attemptsParam) {
    this(idParam, messageIdParam, originParam, candidateParam, contextParam, new Progress(attemptsParam, Claim.NONE));
  }

  /** @param attempts intentos ya reclamados
   * @param claim ownership y contexto */
  public record Progress(int attempts, Claim claim) { }

  /** @return intentos reclamados */
  public int attempts() {
    return progress.attempts();
  }

  /** @return ownership actual */
  public Claim claim() {
    return progress.claim();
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

package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El video no tiene pista de subtítulos cerrados disponible (video privado,
 * restringido o sin CC) — HU 4477, T4485. Es un error permanente: reintentar
 * no cambia el resultado, así que {@link RagErrorClassifier} lo clasifica como
 * no transitorio y el job va directo a la Dead-Letter Queue (CA4). */
public class TranscriptNotFoundException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param url URL del video sin transcripción disponible */
  public TranscriptNotFoundException(String url) {
    super("El video no tiene subtítulos disponibles: " + url);
  }

  /** @param url URL del video sin transcripción disponible
   * @param cause causa original del fallo */
  public TranscriptNotFoundException(String url, Throwable cause) {
    super("El video no tiene subtítulos disponibles: " + url, cause);
  }
}

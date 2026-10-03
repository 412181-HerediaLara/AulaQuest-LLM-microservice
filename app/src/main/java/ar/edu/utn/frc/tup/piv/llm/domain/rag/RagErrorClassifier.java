package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.SocketTimeoutException;

/** Clasifica los fallos de la ingesta asíncrona (HU 4477, T4487) en
 * transitorios —reintentar— o permanentes —Dead-Letter Queue—. Es una regla de
 * negocio pura, sin framework, para poder probarla aislada. */
public final class RagErrorClassifier {
  /** Primer status de la familia 5xx (fallo del servidor remoto). */
  private static final int SERVER_ERROR = 500;

  /** Umbral de error de servidor aplicado por esta instancia. */
  private final int serverErrorStatus;

  /** Crea el clasificador con sus umbrales predeterminados. */
  public RagErrorClassifier() {
    this.serverErrorStatus = SERVER_ERROR;
  }

  /** @param failure fallo capturado al procesar un job de ingesta
   * @return {@code true} si conviene reintentar; {@code false} si va a DLQ */
  public boolean isTransient(Throwable failure) {
    Throwable cause = failure;
    while (cause != null) {
      if (cause instanceof TranscriptNotFoundException) {
        return false;
      }
      if (cause instanceof InvalidDocumentSourceException) {
        // Documento cifrado, tipo no permitido o firma invalida: reintentar con
        // Tika devuelve exactamente el mismo resultado, asi que va directo a DLQ.
        return false;
      }
      if (cause instanceof HtmlExtractionException htmlFailure) {
        return isTransientHttpStatus(htmlFailure.httpStatus());
      }
      if (cause instanceof CourseContentException contentFailure) {
        return isTransientHttpStatus(contentFailure.httpStatus());
      }
      if (cause instanceof SocketTimeoutException) {
        return true;
      }
      cause = cause.getCause();
    }
    // Red/DNS (IOException) y fallos no reconocidos se reintentan; el tope de
    // intentos es la red de seguridad para no perder un job.
    return true;
  }

  /** @param httpStatus status HTTP observado, o {@code 0} si no hubo respuesta
   * @return {@code true} para 0 (red) o 5xx; {@code false} para 4xx */
  private boolean isTransientHttpStatus(int httpStatus) {
    return httpStatus == 0 || httpStatus >= serverErrorStatus;
  }
}

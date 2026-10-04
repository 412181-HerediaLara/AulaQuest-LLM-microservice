package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Excepción de cuota diaria agotada (HU LLM-S18-H01 · T5). Emite HTTP 429 con
 * cabecera Retry-After. */
public final class QuotaExceededException extends ResponseStatusException {
  private static final long serialVersionUID = 1L;
  /** Clave de la función/cuota que se agotó. */
  private final String functionKey;
  /** Segundos a esperar antes de reintentar, informados en la cabecera
   * Retry-After. */
  private final long retryAfterSeconds;

  /** @param functionKeyParam clave de la función/cuota agotada
   * @param retryAfterSecondsParam segundos a esperar antes de reintentar
   * @param message detalle de la excepción, expuesto en la respuesta 429 */
  public QuotaExceededException(String functionKeyParam, long retryAfterSecondsParam, String message) {
    super(HttpStatus.TOO_MANY_REQUESTS, message);
    this.functionKey = functionKeyParam;
    this.retryAfterSeconds = retryAfterSecondsParam;
  }

  /** @return cabeceras HTTP con Retry-After si los segundos son positivos */
  @Override
  public org.springframework.http.HttpHeaders getHeaders() {
    var headers = new org.springframework.http.HttpHeaders();
    if (retryAfterSeconds > 0) {
      headers.set(
          org.springframework.http.HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
    }
    return headers;
  }

  /** @return clave de la función/cuota que se agotó */
  public String getFunctionKey() {
    return functionKey;
  }

  /** @return segundos a esperar antes de reintentar */
  public long getRetryAfterSeconds() {
    return retryAfterSeconds;
  }
}

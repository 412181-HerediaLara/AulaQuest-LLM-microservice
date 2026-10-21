package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.util.MultiValueMap;

/** Excepción de cuota diaria agotada (HU LLM-S18-H01 · T5). Emite HTTP 429 con
 * cabecera Retry-After. */
public final class QuotaExceededException extends CodedException {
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
    super(
        CatalogCodes.LLM_QUOTA_EXCEEDED,
        message,
        retryAfterSecondsParam > 0
            ? Map.of("function", functionKeyParam, "retryAfterSeconds", retryAfterSecondsParam)
            : Map.of("function", functionKeyParam));
    this.functionKey = functionKeyParam;
    this.retryAfterSeconds = retryAfterSecondsParam;
  }

  /** @return cabeceras HTTP con Retry-After si los segundos son positivos */
  public MultiValueMap<String, String> getHeaders() {
    MultiValueMap<String, String> headers = new HttpHeaders();
    if (retryAfterSeconds > 0) {
      headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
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

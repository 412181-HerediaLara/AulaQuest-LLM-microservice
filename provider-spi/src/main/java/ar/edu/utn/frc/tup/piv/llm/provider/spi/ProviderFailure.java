package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.io.Serializable;
import java.util.Objects;

/** Información segura del fallo; nunca contiene mensajes, bodies ni headers.
 * @param category categoría observada, sin acciones de resiliencia
 * @param httpStatus status estructurado, o {@code null} si no existe
 * @param economicExhausted código explícito de cuota económica, no rate limit */
public record ProviderFailure(ProviderFailureCategory category, Integer httpStatus, boolean economicExhausted) implements Serializable {
  /** Versión del contrato serializado. */
  private static final long serialVersionUID = 1L;
  /** Fallo sin información normalizada, usado también por excepciones legacy. */
  public static final ProviderFailure UNKNOWN = of(ProviderFailureCategory.UNKNOWN);
  /** Inicio del rango de rechazos HTTP de solicitud. */
  private static final int HTTP_CLIENT_ERROR = 400;
  /** Inicio del rango de fallos HTTP del servidor. */
  private static final int HTTP_SERVER_ERROR = 500;
  /** Fin exclusivo del rango de fallos HTTP del servidor. */
  private static final int HTTP_SERVER_ERROR_END = 600;
  /** HTTP sin autenticación aceptada. */
  private static final int HTTP_UNAUTHORIZED = 401;
  /** HTTP acceso prohibido. */
  private static final int HTTP_FORBIDDEN = 403;
  /** HTTP recurso ausente. */
  private static final int HTTP_NOT_FOUND = 404;
  /** HTTP request entity too large. */
  private static final int HTTP_PAYLOAD_TOO_LARGE = 413;
  /** HTTP timeout informado por el servidor. */
  private static final int HTTP_TIMEOUT = 408;
  /** HTTP límite de capacidad. */
  private static final int HTTP_CAPACITY_LIMITED = 429;

  /** Compatibilidad: un status aislado nunca demuestra agotamiento económico.
   * @param categoryParam categoría
   * @param status status HTTP */
  public ProviderFailure(ProviderFailureCategory categoryParam, Integer status) {
    this(categoryParam, status, false);
  }

  /** @param category categoría obligatoria
   * @param httpStatus status opcional, obtenido sin inspeccionar mensajes */
  public ProviderFailure {
    Objects.requireNonNull(category, "category");
  }

  /** @param category categoría observada
   * @return fallo sin respuesta HTTP disponible */
  public static ProviderFailure of(ProviderFailureCategory category) {
    return new ProviderFailure(category, null);
  }

  /** @param status status expuesto por el transporte
   * @return categoría y status, sin inferir la causa de negocio del rechazo */
  public static ProviderFailure http(int status) {
    ProviderFailureCategory category = switch (status) {
      case HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> ProviderFailureCategory.ACCESS_DENIED;
      case HTTP_NOT_FOUND -> ProviderFailureCategory.RESOURCE_NOT_FOUND;
      case HTTP_TIMEOUT -> ProviderFailureCategory.TIMEOUT;
      case HTTP_PAYLOAD_TOO_LARGE -> ProviderFailureCategory.REQUEST_TOO_LARGE;
      case HTTP_CAPACITY_LIMITED -> ProviderFailureCategory.CAPACITY_LIMITED;
      default -> httpRange(status);
    };
    return new ProviderFailure(category, status);
  }

  private static ProviderFailureCategory httpRange(int status) {
    if (status >= HTTP_SERVER_ERROR && status < HTTP_SERVER_ERROR_END) {
      return ProviderFailureCategory.PROVIDER_FAILURE;
    }
    return status >= HTTP_CLIENT_ERROR && status < HTTP_SERVER_ERROR
        ? ProviderFailureCategory.INVALID_REQUEST : ProviderFailureCategory.UNKNOWN;
  }
}

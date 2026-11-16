package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.Set;

/** Identifica fallas por límite de tasa o capacidad de un proveedor LLM. */
public final class ProviderRateLimits {
  /** HTTP 429 Too Many Requests. */
  public static final int RATE_LIMITED = 429;
  /** Codes of failures raised before dispatching to the provider. */
  private static final Set<String> PRE_DISPATCH_CODES = Set.of("SECRET_STORE_UNAVAILABLE");
  /** HTTP 503 Service Unavailable. */
  public static final int UNAVAILABLE = 503;
  /** First HTTP status of the server error range (5xx). */
  private static final int SERVER_ERROR_FIRST = 500;
  /** Last HTTP status of the server error range (5xx). */
  private static final int SERVER_ERROR_LAST = 599;

  private ProviderRateLimits() {
  }

  /** Determina si una falla del proveedor se debe a saturación temporal de tasa
   * o capacidad.
   * @param failure excepción del proveedor
   * @return si la falla es 429, 503 o categoría CAPACITY_LIMITED */
  public static boolean isRateLimited(ProviderException failure) {
    if (failure == null) {
      return false;
    }
    var metadata = failure.metadata();
    return metadata != null && (Integer.valueOf(RATE_LIMITED).equals(metadata.httpStatus())
        || Integer.valueOf(UNAVAILABLE).equals(metadata.httpStatus())
        || metadata.category() == ProviderFailureCategory.CAPACITY_LIMITED);
  }

  /** Decides whether a provider failure is temporary and worth retrying.
   * Deterministic rejections and failures before dispatch are never transient.
   * @param failure excepción del proveedor
   * @return true for HTTP 429, 5xx, CAPACITY_LIMITED, TIMEOUT,
   *     TRANSPORT_FAILURE or PROVIDER_FAILURE raised by the provider */
  public static boolean isTransient(ProviderException failure) {
    if (failure == null) {
      return false;
    }
    var metadata = failure.metadata();
    if (metadata == null || PRE_DISPATCH_CODES.contains(failure.code())) {
      return false;
    }
    Integer status = metadata.httpStatus();
    if (status != null && (status == RATE_LIMITED || status >= SERVER_ERROR_FIRST && status <= SERVER_ERROR_LAST)) {
      return true;
    }
    return switch (metadata.category()) {
      case CAPACITY_LIMITED, TIMEOUT, TRANSPORT_FAILURE, PROVIDER_FAILURE -> true;
      default -> false;
    };
  }
}

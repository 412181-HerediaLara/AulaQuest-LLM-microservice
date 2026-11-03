package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;

/** Identifica fallas por límite de tasa o capacidad de un proveedor LLM. */
public final class ProviderRateLimits {
  /** HTTP 429 Too Many Requests. */
  public static final int RATE_LIMITED = 429;
  /** HTTP 503 Service Unavailable. */
  public static final int UNAVAILABLE = 503;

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
}

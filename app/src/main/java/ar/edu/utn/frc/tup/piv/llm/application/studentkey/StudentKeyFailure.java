package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;

/** Por qué la key de un alumno no sirvió. El texto del proveedor nunca llega al
 * cliente: solo esta razón. */
public enum StudentKeyFailure {
  /** El curso exige la key del alumno y no tiene una que sirva. */
  STUDENT_KEY_REQUIRED,
  /** El proveedor rechazó la key. */
  STUDENT_KEY_INVALID,
  /** La key no tiene cuota o llegó al límite del proveedor. */
  STUDENT_KEY_QUOTA,
  /** Cualquier otra falla del proveedor. */
  STUDENT_KEY_FAILED,
  /** The credential changed during the turn. */
  STUDENT_KEY_CHANGED,
  /** The credential is suspended. */
  STUDENT_KEY_SUSPENDED;

  /** @param failure falla del proveedor
   * @return la razón que corresponde */
  public static StudentKeyFailure of(ProviderException failure) {
    ProviderFailureCategory category = failure.category();
    boolean quota = category == ProviderFailureCategory.CAPACITY_LIMITED || failure.metadata().economicExhausted()
        || "PROVIDER_HTTP_429".equals(failure.code());
    if (quota) {
      return STUDENT_KEY_QUOTA;
    }
    boolean denied = category == ProviderFailureCategory.ACCESS_DENIED
        || "INVALID_CREDENTIAL".equals(failure.code()) || "PROVIDER_AUTHENTICATION_FAILED".equals(failure.code());
    return denied ? STUDENT_KEY_INVALID : STUDENT_KEY_FAILED;
  }
}

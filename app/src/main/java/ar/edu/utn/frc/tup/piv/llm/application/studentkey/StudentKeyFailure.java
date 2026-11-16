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
  STUDENT_KEY_SUSPENDED,
  /** El modelo que el curso fijó no tiene una retención conocida para ese nivel y
   * el ADMIN no lo aceptó: la key del alumno no puede usarse en ASISTIDO ni AGENTE. */
  STUDENT_KEY_RETENTION_NOT_ALLOWED;

  /** Profundidad máxima de la cadena de causas que se recorre. */
  private static final int MAX_CAUSES = 16;

  /** @param failure lo que falló al llamar con la key del alumno
   * @return si en su cadena de causas hay una falla del proveedor */
  public static boolean providerFault(Throwable failure) {
    return providerOf(failure) != null;
  }

  /** @param failure lo que falló al llamar con la key del alumno
   * @return la razón de la falla del proveedor que trae, o la genérica */
  public static StudentKeyFailure of(Throwable failure) {
    ProviderException provider = providerOf(failure);
    return provider == null ? STUDENT_KEY_FAILED : of(provider);
  }

  private static ProviderException providerOf(Throwable failure) {
    Throwable cause = failure;
    for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
      if (cause instanceof ProviderException provider) {
        return provider;
      }
      cause = cause.getCause();
    }
    return null;
  }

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

package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyFailure;
import java.util.List;
import java.util.Map;

/** El 424 del cuaderno cuando la key que eligió el alumno no sirve: nunca cae a
 * la del curso; solo el alumno la cambia en la configuración. */
public final class StudentKeyFailures {
  /** Motivo cuando el proveedor rechazó la key (401/403 o revocada). */
  public static final String INVALID_KEY = "invalid_key";
  /** Motivo cuando el proveedor limitó la key (429). */
  public static final String RATE_LIMITED = "rate_limited";
  /** Motivo cuando la cuenta de la key se quedó sin saldo. */
  public static final String QUOTA_EXHAUSTED = "quota_exhausted";

  private StudentKeyFailures() { }

  /** @param provider proveedor de la key
   * @param reason invalid_key, rate_limited o quota_exhausted
   * @param cause falla del proveedor, o {@code null} si ya estaba marcada
   * @return el 424 {@code LLM_STUDENT_KEY_FAILED} */
  public static CodedException failed(String provider, String reason, Throwable cause) {
    return new CodedException(CatalogCodes.LLM_STUDENT_KEY_FAILED, "Tu key de " + provider
        + " no está respondiendo. Revisala o elegí la key del curso en la configuración del cuaderno.",
        Map.of("provider", provider, "reason", reason), List.of(), cause);
  }

  /** @param stored razón de la última falla (STUDENT_KEY_*), o {@code null}
   * @return el motivo del contrato: sin saldo si fue por cuota; si no, key rechazada */
  public static String reasonOfStored(String stored) {
    return StudentKeyFailure.STUDENT_KEY_QUOTA.name().equals(stored) ? QUOTA_EXHAUSTED : INVALID_KEY;
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import java.util.Map;

/** Falla de la key del alumno, con una razón estable (reason).
 * El detalle es fijo: nunca lleva la key ni el texto del proveedor. */
public final class StudentKeyException extends CodedException {
  private static final long serialVersionUID = 1L;
  /** Código del catálogo de errores. */
  private static final String CODE = CatalogCodes.LLM_STUDENT_KEY;
  /** Estado HTTP de una key que el proveedor no acepta. */
  private static final int FAILED_DEPENDENCY = 424;
  /** Estado HTTP de un consentimiento que falta. */
  private static final int UNPROCESSABLE = 422;
  /** Razón cuando falta el consentimiento. */
  public static final String CONSENT_REQUIRED = "STUDENT_KEY_CONSENT_REQUIRED";

  /** Razón estable que se publica en la respuesta. */
  private final String failureReason;

  private StudentKeyException(String reasonParam, String detail, int status) {
    super(CODE, detail, Map.of());
    this.failureReason = reasonParam;
    withHttpStatus(status);
  }

  /** @param failure razón de la falla del proveedor
   * @return 424 con la razón y un detalle genérico */
  public static StudentKeyException rejected(StudentKeyFailure failure) {
    return new StudentKeyException(failure.name(),
        "Tu key no pudo usarse con el proveedor. Revisala o reemplazala e intentá de nuevo.", FAILED_DEPENDENCY);
  }

  /** @return 422: el consentimiento falta, es falso o es de una versión vieja */
  public static StudentKeyException consentRequired() {
    return new StudentKeyException(CONSENT_REQUIRED,
        "Tenés que aceptar la versión vigente del consentimiento para guardar tu key.", UNPROCESSABLE);
  }

  /** @return razón estable de la respuesta */
  public String reason() {
    return failureReason;
  }
}

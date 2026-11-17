package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import java.util.Map;
import java.util.List;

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
  /** Qué se usará en el turno siguiente; {@code null} fuera de un turno del
   * asistente. */
  private NextTurnSource nextSource;
  /** Keys que se saltearon al decidir el turno. */
  private transient List<SkippedKey> skippedList = List.of();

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

  /** @param failure razón de la falla
   * @param source qué se usará en el turno siguiente
   * @param skipped keys que se saltearon al decidir el turno, sin la key ni
   *     su máscara
   * @return 424 del asistente: razón, fuente del turno siguiente y keys
   *     salteadas */
  public static StudentKeyException inTurn(StudentKeyFailure failure, NextTurnSource source,
      List<SkippedKey> skipped) {
    StudentKeyException exception = failure == StudentKeyFailure.STUDENT_KEY_REQUIRED
        ? new StudentKeyException(failure.name(),
            "Este curso pide tu key propia y no hay una que sirva. Cargala o reemplazala e intentá de nuevo.",
            FAILED_DEPENDENCY)
        : failure == StudentKeyFailure.STUDENT_KEY_RETENTION_NOT_ALLOWED
        ? new StudentKeyException(failure.name(),
            "El modelo de este curso no puede usarse con tu key en este nivel: solo está habilitado para el tutor."
            + " El docente o el administrador deben habilitarlo para este nivel.", FAILED_DEPENDENCY)
        : rejected(failure);
    exception.nextSource = source;
    exception.skippedList = skipped == null ? List.of() : List.copyOf(skipped);
    return exception;
  }

  /** @return qué se usará en el turno siguiente, si la falla ocurrió en un turno */
  public NextTurnSource nextTurnSource() {
    return nextSource;
  }

  /** @return keys que se saltearon al decidir el turno */
  public List<SkippedKey> skippedKeys() {
    return skippedList;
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

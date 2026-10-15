package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Falla de dominio del reproceso seguro de una evaluación afectada por un
 * incidente de skill (D-132). El {@code code} es estable y ciego; el futuro
 * endpoint lo traduce a RFC 7807 sin exponer detalles internos. */
public class SkillIncidentReprocessingException extends RuntimeException {

  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** Código estable de la falla. */
  private final String errorCode;

  /** @param codeParam código estable de la falla
   * @param message detalle seguro de la falla */
  public SkillIncidentReprocessingException(String codeParam, String message) {
    super(message);
    this.errorCode = codeParam;
  }

  /** @param codeParam código estable de la falla
   * @param message detalle seguro de la falla
   * @param cause causa original, preservada para diagnóstico */
  public SkillIncidentReprocessingException(String codeParam, String message, Throwable cause) {
    super(message, cause);
    this.errorCode = codeParam;
  }

  /** @return código estable de la falla */
  public String code() {
    return errorCode;
  }
}

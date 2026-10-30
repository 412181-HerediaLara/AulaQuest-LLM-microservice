package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Bundle de rúbrica que no cumple las reglas; lleva todos los errores juntos. */
public class InvalidRubricBundleException extends RuntimeException {
  /** Esquema distinto del único admitido. */
  public static final String SCHEMA_UNSUPPORTED = "RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED";
  /** Cualquier otra regla del bundle. */
  public static final String INVALID = "RUBRIC_BUNDLE_INVALID";
  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /** Código estable del rechazo. */
  private final String errorCode;
  /** Errores por campo. */
  private final transient List<BundleViolation> errors;

  /** @param codeParam {@link #SCHEMA_UNSUPPORTED} o {@link #INVALID}
   * @param errorsParam errores por campo, al menos uno */
  public InvalidRubricBundleException(String codeParam, List<BundleViolation> errorsParam) {
    super("El bundle de rúbrica no es válido");
    this.errorCode = codeParam;
    this.errors = List.copyOf(errorsParam);
  }

  /** @return código estable del rechazo */
  public String code() {
    return errorCode;
  }

  /** @return errores por campo */
  public List<BundleViolation> violations() {
    return errors;
  }
}

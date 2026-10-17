package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Conflicto de calibración que la UI tiene que distinguir: se responde 409 con un
 * {@code code} estable y el mismo detalle en castellano. Es un
 * {@link IllegalStateException}, así que quien ya lo esperaba no cambia. */
public class CalibrationConflictException extends IllegalStateException {
  private static final long serialVersionUID = 1L;
  /** Código estable del conflicto ({@code CALIBRATION_*}). */
  private final String code;

  /** @param codeParam código estable del conflicto
   * @param detail detalle seguro para mostrar */
  public CalibrationConflictException(String codeParam, String detail) {
    super(detail);
    this.code = codeParam;
  }

  /** @return código estable del conflicto */
  public String code() {
    return code;
  }
}

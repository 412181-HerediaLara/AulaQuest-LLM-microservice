package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Pedido de calibración inválido que la UI tiene que distinguir: se responde 422 con
 * un {@code code} estable y el mismo detalle en castellano. Es un
 * {@link IllegalArgumentException}, así que quien ya lo esperaba no cambia. */
public class CalibrationRejectedException extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;
  /** Código estable del rechazo ({@code CALIBRATION_*}). */
  private final String code;

  /** @param codeParam código estable del rechazo
   * @param detail detalle seguro para mostrar */
  public CalibrationRejectedException(String codeParam, String detail) {
    super(detail);
    this.code = codeParam;
  }

  /** @return código estable del rechazo */
  public String code() {
    return code;
  }
}

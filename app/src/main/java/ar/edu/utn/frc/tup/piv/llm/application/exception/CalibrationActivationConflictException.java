package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Señala que otra transacción activó una calibración del curso antes del
 * commit de la operación actual. */
public class CalibrationActivationConflictException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Código estable que el adaptador HTTP expone como conflicto. */
  public static final String CODE = "CALIBRATION_ACTIVATION_CONFLICT";

  /** Construye el conflicto sin filtrar detalles de la persistencia. */
  public CalibrationActivationConflictException() {
    super(CODE);
  }
}

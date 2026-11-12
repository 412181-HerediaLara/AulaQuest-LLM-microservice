package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/** El camino con IA no pudo responder: proveedor caído, sin modelo asignado,
 * respuesta inválida o bolsa agotada. Se conserva el resultado sin IA. Si la
 * causa fue un corte de la política de la organización, lleva su motivo. */
public class AiCorrectionUnavailableException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Motivo de la política que cortó la IA, o {@code null} si no fue un corte. */
  private final String policyReason;

  /** @param message motivo, sin datos del alumno
   * @param cause falla original */
  public AiCorrectionUnavailableException(String message, Throwable cause) {
    this(message, cause, null);
  }

  /** @param message motivo, sin datos del alumno
   * @param cause falla original
   * @param unavailableReasonParam motivo de política, o {@code null} */
  public AiCorrectionUnavailableException(String message, Throwable cause, String unavailableReasonParam) {
    super(message, cause);
    this.policyReason = unavailableReasonParam;
  }

  /** @return el motivo de política, o {@code null} si la IA falló por otra causa */
  public String unavailableReason() {
    return policyReason;
  }
}

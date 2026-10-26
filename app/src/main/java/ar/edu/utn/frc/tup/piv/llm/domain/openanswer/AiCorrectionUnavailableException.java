package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/** El camino con IA no pudo responder: proveedor caído, sin modelo asignado,
 * respuesta inválida o bolsa agotada. Se conserva el resultado sin IA. */
public class AiCorrectionUnavailableException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** @param message motivo, sin datos del alumno
   * @param cause falla original */
  public AiCorrectionUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}

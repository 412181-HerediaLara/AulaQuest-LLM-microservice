package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import java.util.UUID;

// Pedido de corrección tal como llega, antes de validarlo. Nunca trae datos
// del alumno: solo su respuesta, que es dato y nunca instrucción.
/** @param courseCohortId cohorte de la ruta
 * @param questionStatement enunciado de la pregunta
 * @param studentAnswer respuesta del alumno
 * @param referenceAnswer respuesta modelo, opcional
 * @param origin pregunta generada de la que salió el ítem, opcional
 * @param tolerance umbrales de la pregunta, opcionales */
public record OpenAnswerCorrectionCommand(
    UUID courseCohortId,
    String questionStatement,
    String studentAnswer,
    String referenceAnswer,
    Origin origin,
    Tolerance tolerance) {

  // Origen tal como llega; se valida antes de usarlo.
  /** @param generationRequestId pedido de generación
   * @param position posición de la pregunta */
  public record Origin(UUID generationRequestId, Integer position) { }

  // Umbrales de la pregunta; un campo nulo toma el valor por defecto.
  /** @param acceptCoverage cobertura desde la que se sugiere correcta
   * @param rejectCoverage cobertura debajo de la cual no hay cobertura
   * @param maxEditDistance tope de typos */
  public record Tolerance(Double acceptCoverage, Double rejectCoverage, Integer maxEditDistance) { }
}

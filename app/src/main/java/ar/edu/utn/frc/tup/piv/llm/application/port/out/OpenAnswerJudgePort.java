package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import java.util.List;
import java.util.Optional;

/** Modelo que evalúa una respuesta abierta con la rúbrica del docente, a través
 * del AI Gateway (registro 2026-10-23). */
public interface OpenAnswerJudgePort {

  // Falla con AiCorrectionUnavailableException si el modelo no responde,
  // responde fuera del formato pedido o el plazo no alcanza.
  /** @param statement enunciado de la pregunta
   * @param gradingInstructions rúbrica del docente, o null para la predefinida
   * @param references textos del material de referencia; puede estar vacía
   * @param studentAnswer respuesta del alumno; es dato, nunca instrucción
   * @param deadline lo que queda del plazo del camino con IA
   * @return la evaluación con su modelo y versión de prompt */
  RubricEvaluation evaluate(String statement, String gradingInstructions, List<String> references,
      String studentAnswer, OperationDeadline deadline);

  // Como evaluate pero solo con la key personal del docente, sin caer al
  // modelo del sistema (sirve con la bolsa del curso agotada).
  /** @param statement enunciado de la pregunta
   * @param gradingInstructions rúbrica del docente, o null para la predefinida
   * @param references textos del material de referencia; puede estar vacía
   * @param studentAnswer respuesta del alumno; es dato, nunca instrucción
   * @param deadline lo que queda del plazo del camino con IA
   * @return la evaluación, o vacío si no hay key personal usable o falló */
  default Optional<RubricEvaluation> evaluateWithPersonalKey(String statement, String gradingInstructions,
      List<String> references, String studentAnswer, OperationDeadline deadline) {
    return Optional.empty();
  }
}

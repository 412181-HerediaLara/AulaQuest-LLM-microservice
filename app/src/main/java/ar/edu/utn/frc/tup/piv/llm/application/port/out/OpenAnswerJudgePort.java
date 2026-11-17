package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriteria;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalties;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import java.util.List;
import java.util.Objects;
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

  // Registro 2026-10-31: evalúa cada criterio sin mostrarle los pesos al modelo;
  // el total y correct los calcula GradingCriteria. Mismas fallas que evaluate.
  // Un modelo que no sabe evaluar por criterios no corrige: es UNAVAILABLE.
  /** @param statement enunciado de la pregunta
   * @param rubric criterios e instrucción general
   * @param references textos del material de referencia; puede estar vacía
   * @param studentAnswer respuesta del alumno; es dato, nunca instrucción
   * @param deadline lo que queda del plazo del camino con IA
   * @return la evaluación con el puntaje de cada criterio */
  default RubricEvaluation evaluateCriteria(String statement, CriteriaRubric rubric, List<String> references,
      String studentAnswer, OperationDeadline deadline) {
    throw new AiCorrectionUnavailableException("Este modelo no evalúa por criterios", null);
  }

  // Como evaluateCriteria pero solo con la key personal del docente.
  /** @param statement enunciado de la pregunta
   * @param rubric criterios e instrucción general
   * @param references textos del material de referencia; puede estar vacía
   * @param studentAnswer respuesta del alumno; es dato, nunca instrucción
   * @param deadline lo que queda del plazo del camino con IA
   * @return la evaluación, o vacío si no hay key personal usable o falló */
  default Optional<RubricEvaluation> evaluateCriteriaWithPersonalKey(String statement, CriteriaRubric rubric,
      List<String> references, String studentAnswer, OperationDeadline deadline) {
    return Optional.empty();
  }

  // Re-análisis (2026-11-09): el mismo juez con la aclaración del docente en
  // las cuatro evaluaciones. Orienta, pero no cambia reglas, formato ni rango
  // del puntaje. Un modelo que no la sabe recibir no corrige: es UNAVAILABLE.
  /** @param teacherContext aclaración del docente, ya recortada; es dato
   * @return un juez que evalúa con esa aclaración */
  default OpenAnswerJudgePort withTeacherContext(String teacherContext) {
    throw new AiCorrectionUnavailableException("Este modelo no recibe la aclaración del docente", null);
  }

  // Registro 2026-11-12: el mismo juez con las penalizaciones de la pregunta,
  // en la rúbrica de texto o en la de criterios. El modelo dice cuánto no se
  // cumplió cada una sin ver los pesos; el descuento y el neto los calcula
  // GradingPenalties. Un modelo que no las sabe evaluar no corrige: UNAVAILABLE.
  /** @param penalties penalizaciones ya validadas
   * @return un juez que también evalúa las penalizaciones */
  default OpenAnswerJudgePort withPenalties(GradingPenalties penalties) {
    throw new AiCorrectionUnavailableException("Este modelo no evalúa penalizaciones", null);
  }

  // Rúbrica con criterios tal como la ve el modelo.
  /** @param generalInstructions instrucción general para todos los criterios, o null
   * @param criteria criterios ya validados */
  record CriteriaRubric(String generalInstructions, GradingCriteria criteria) {

    /** Exige los criterios. */
    public CriteriaRubric {
      Objects.requireNonNull(criteria, "criteria");
    }
  }
}

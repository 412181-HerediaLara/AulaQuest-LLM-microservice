package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricSuggestion;

/**
 * Pide al modelo, por el AI Gateway, una rúbrica para una pregunta abierta
 * (L5). El curso y la cuota salen del {@code AiCallScope} vigente; quien lo
 * usa no conoce proveedor, modelo ni credenciales.
 */
public interface OpenAnswerRubricSuggesterPort {

  /** Sugiere una rúbrica; los textos del docente viajan como dato.
   * @param statement enunciado de la pregunta
   * @param currentRubric rúbrica actual del docente, o {@code null}
   * @param referenceAnswer respuesta modelo, o {@code null}
   * @param deadline plazo total de la sugerencia
   * @return la rúbrica sugerida */
  RubricSuggestion suggest(String statement, String currentRubric, String referenceAnswer,
      OperationDeadline deadline);
}

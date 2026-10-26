package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionPath;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;

// Resultado de una corrección: lo que se responde y lo que se guarda bajo la
// clave de idempotencia para devolver lo mismo ante un reintento. Una
// respuesta guardada antes del registro del 2026-10-23 no trae aiOutcome ni
// evaluation: se lee igual y sale sin esos campos.
// `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
// - verdict: sugerencia de corrección.
// - path: camino que la resolvió.
// - referenceKind: de dónde salió el material.
// - suspectAnswer: si la respuesta parece traer instrucciones a un modelo.
// - correctorVersion: versión de las reglas aplicadas.
// - aiOutcome: qué pasó con la IA; null en respuestas guardadas antes.
// - evaluation: evaluación con la rúbrica, solo con la IA aplicada.
public record OpenAnswerCorrectionResult(
    CorrectionVerdict verdict,
    CorrectionPath path,
    ReferenceKind referenceKind,
    boolean suspectAnswer,
    String correctorVersion,
    AiOutcome aiOutcome,
    RubricEvaluation evaluation) {

  /** Una respuesta dudosa nunca se da por buena sin el docente (L7, CA3), y
   * solo la IA aplicada trae la evaluación y el camino con IA.
   * @throws IllegalArgumentException si el resultado no es coherente */
  public OpenAnswerCorrectionResult {
    if (path == CorrectionPath.NO_AI && !verdict.needsReview()) {
      throw new IllegalArgumentException("El camino sin IA siempre sale con needs_review");
    }
    if (aiOutcome != null) {
      boolean applied = aiOutcome == AiOutcome.APPLIED;
      if (applied != (path == CorrectionPath.AI) || applied != (evaluation != null)) {
        throw new IllegalArgumentException(
            "Solo una corrección con IA aplicada usa el camino con IA y trae su evaluación");
      }
    }
  }
}

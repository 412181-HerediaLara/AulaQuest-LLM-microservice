package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JustificationLeakGuard;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Revisa las justificaciones del evaluador antes de aceptar una evaluación
 * (US #4993, tarea #5006): ninguna puede reproducir un tramo largo de los
 * criterios o anclas de la rúbrica ni de la apertura del prompt interno. La
 * instrucción de formato queda fuera: son frases que una justificación
 * legítima puede repetir. */
final class EvaluatorOutputGuard {
  /** Detector de tramos copiados. */
  private final JustificationLeakGuard guard;
  /** Donde se cuenta cada detección. */
  private final EvaluationOutcomeRecorder outcomes;

  /** @param minLeakChars caracteres seguidos que cuentan como fuga
   * @param outcomesParam registro de la métrica de detecciones */
  EvaluatorOutputGuard(int minLeakChars, EvaluationOutcomeRecorder outcomesParam) {
    this.guard = new JustificationLeakGuard(minLeakChars);
    this.outcomes = outcomesParam;
  }

  /** Falla si alguna justificación filtra contenido interno. El mensaje solo
   * nombra la dimensión y el largo del tramo: nunca el texto.
   * @param justifications justificación por clave de dimensión
   * @param dimensions dimensiones de la rúbrica con que se evaluó
   * @param skillInstructions directivas de skills que entraron en el prompt
   * @throws IllegalStateException si hay una fuga */
  void requireNoLeak(
      Map<String, String> justifications,
      List<EffectiveDimension> dimensions,
      List<String> skillInstructions) {
    List<String> sensitive = sensitiveTexts(dimensions);
    sensitive.addAll(skillInstructions);
    for (Map.Entry<String, String> entry : justifications.entrySet()) {
      if (guard.leaks(entry.getValue(), sensitive)) {
        if (outcomes != null) {
          outcomes.recordJustificationLeak();
        }
        throw new IllegalStateException(
            "la justificación de '" + entry.getKey() + "' reproduce "
                + guard.longestOverlap(entry.getValue(), sensitive)
                + " caracteres seguidos del contenido interno del prompt");
      }
    }
  }

  private static List<String> sensitiveTexts(List<EffectiveDimension> dimensions) {
    List<String> texts = new ArrayList<>();
    texts.add(EvaluatorPrompt.OPENING);
    for (EffectiveDimension dimension : dimensions) {
      texts.add(dimension.criterion());
      if (dimension.anchors() != null) {
        addAnchor(texts, dimension.anchors().low());
        addAnchor(texts, dimension.anchors().medium());
        addAnchor(texts, dimension.anchors().high());
      }
    }
    return texts;
  }

  private static void addAnchor(List<String> texts, RubricDraftService.Anchor anchor) {
    if (anchor != null) {
      texts.add(anchor.behavior());
      texts.add(anchor.example());
    }
  }
}

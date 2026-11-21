package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorSchemaViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JustificationLeakGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ResolvedDeploymentUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Revisa las justificaciones del evaluador antes de aceptar una evaluación
 * (US #4993, tarea #5006): ninguna puede reproducir un tramo largo de los
 * criterios o anclas de la rúbrica ni de la apertura del prompt interno. La
 * instrucción de formato queda fuera: son frases que una justificación
 * legítima puede repetir. */
final class EvaluatorOutputGuard {
  /** Cuántas causas encadenadas se revisan como máximo. */
  private static final int MAX_CAUSE_DEPTH = 8;
  /** Detector de tramos copiados. */
  private final JustificationLeakGuard guard;
  /** Donde se cuenta cada detección. */
  private final EvaluationOutcomeRecorder outcomes;

  /** Diagnóstico estructurado que nunca conserva el texto copiado. */
  static final class JustificationLeak extends IllegalStateException {
    private static final long serialVersionUID = 1L;
    /** Clave segura de la dimensión afectada. */
    private final String dimensionKey;
    /** Longitud del tramo coincidente, sin conservar el texto. */
    private final int overlapChars;

    JustificationLeak(String dimensionParam, int overlapParam) {
      super("La justificación reproduce contenido interno del prompt");
      this.dimensionKey = dimensionParam != null && dimensionParam.matches("[a-zA-Z0-9_]{1,40}")
          ? dimensionParam : "unknown";
      this.overlapChars = overlapParam;
    }

    String dimension() {
      return dimensionKey;
    }

    int overlap() {
      return overlapChars;
    }
  }

  /** Solo agrega metadatos comprobados y sanitizados.
   * Nunca registra el mensaje de la excepción.
   * @param cause causa original del diferimiento
   * @return diagnóstico seguro o cadena vacía */
  static String safeDiagnostic(Throwable cause) {
    if (cause instanceof JustificationLeak leak) {
      return " [dimension='" + leak.dimension() + "', overlap=" + leak.overlap()
          + " caracteres seguidos]";
    }
    if (cause instanceof TruncatedModelResponseException) {
      return " [respuesta truncada por el tope de salida]";
    }
    if (cause instanceof EvaluatorSchemaViolation schema) {
      return " [violation=" + schema.violation()
          + (schema.dimension().isEmpty() ? "" : ", dimension='" + schema.dimension() + "'") + "]";
    }
    return unavailableDeployment(cause);
  }

  /** El Gateway envuelve la falla del adapter: se busca en la cadena de causas el
   * deployment que no se pudo invocar. Sin esto el diferimiento solo decía
   * MODEL_UNAVAILABLE y no qué deployment ni por qué.
   * @param cause causa original del diferimiento
   * @return motivo y deployment, o cadena vacía */
  private static String unavailableDeployment(Throwable cause) {
    Throwable current = cause;
    for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
      if (current instanceof ResolvedDeploymentUnavailableException unavailable) {
        return " [causa=" + unavailable.reason() + ", deployment=" + unavailable.deploymentId() + "]";
      }
      current = current.getCause();
    }
    return "";
  }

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
        throw new JustificationLeak(
            entry.getKey(), guard.longestOverlap(entry.getValue(), sensitive));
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

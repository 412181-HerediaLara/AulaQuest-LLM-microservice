package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** @param learnerId alumno evaluado
 * @param rubric rúbrica y evaluador con que se evaluó
 * @param score nota original de la IA
 * @param dimensions dimensiones en el orden de la rúbrica
 * @param justifications justificación por clave de dimensión
 * @param withoutCalibrationRun sin calibración vigente que la respalde */
public record PublishedEvaluationForRelease(
    UUID learnerId,
    Rubric rubric,
    int score,
    List<Dimension> dimensions,
    Map<String, String> justifications,
    boolean withoutCalibrationRun) {

  /** Copia las colecciones para que la vista sea inmutable. */
  public PublishedEvaluationForRelease {
    dimensions = List.copyOf(dimensions);
    justifications = Map.copyOf(justifications);
  }

  /** Evaluación respaldada por una calibración.
   * @param learnerParam alumno evaluado
   * @param rubricParam rúbrica y evaluador con que se evaluó
   * @param scoreParam nota original de la IA
   * @param dimensionsParam dimensiones en el orden de la rúbrica
   * @param justificationsParam justificación por clave de dimensión */
  public PublishedEvaluationForRelease(
      UUID learnerParam,
      Rubric rubricParam,
      int scoreParam,
      List<Dimension> dimensionsParam,
      Map<String, String> justificationsParam) {
    this(learnerParam, rubricParam, scoreParam, dimensionsParam, justificationsParam, false);
  }

  /** @param versionId versión de rúbrica aplicada
   * @param kind clase de rúbrica, tal como se guardó
   * @param provider proveedor que evaluó
   * @param model modelo que evaluó */
  public record Rubric(UUID versionId, String kind, String provider, String model) { }

  /** @param key clave de la dimensión
   * @param weight peso porcentual de la dimensión
   * @param score nota original de la dimensión */
  public record Dimension(String key, BigDecimal weight, int score) { }
}

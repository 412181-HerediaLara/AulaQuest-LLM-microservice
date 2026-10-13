package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Umbrales del clasificador heurístico de páginas (HU #3989, tarea 3990),
 * configurables sin recompilar.
 * @param textDensityThreshold densidad textual mínima para considerar que la
 *     página tiene texto propio, 0..1
 * @param imageAreaRatioThreshold cobertura de imagen mínima para considerar
 *     que la imagen domina la página, 0..1 */
@ConfigurationProperties(prefix = "llm.rag.page-classifier")
public record RagPageClassifierProperties(
    Double textDensityThreshold, Double imageAreaRatioThreshold) {

  /** Umbral de densidad textual por defecto. */
  private static final double DEFAULT_TEXT_DENSITY_THRESHOLD = 0.15;
  /** Umbral de cobertura de imagen por defecto. */
  private static final double DEFAULT_IMAGE_AREA_RATIO_THRESHOLD = 0.30;

  /** Aplica los valores por defecto y valida que ambos umbrales sean
   * proporciones. */
  public RagPageClassifierProperties {
    textDensityThreshold =
        textDensityThreshold != null ? textDensityThreshold : DEFAULT_TEXT_DENSITY_THRESHOLD;
    imageAreaRatioThreshold =
        imageAreaRatioThreshold != null
            ? imageAreaRatioThreshold
            : DEFAULT_IMAGE_AREA_RATIO_THRESHOLD;

    if (textDensityThreshold < 0.0 || textDensityThreshold > 1.0) {
      throw new IllegalArgumentException("textDensityThreshold debe estar entre 0 y 1");
    }
    if (imageAreaRatioThreshold < 0.0 || imageAreaRatioThreshold > 1.0) {
      throw new IllegalArgumentException("imageAreaRatioThreshold debe estar entre 0 y 1");
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Clasificador heurístico de páginas (HU #3989, tarea 3990): decide el tipo
 * de página y su ruta de extracción a partir de la evidencia medible
 * (densidad textual y cobertura de imágenes). Puro y determinístico, sin
 * Spring ni librerías de PDF: los umbrales llegan por construcción, desde
 * `llm.rag.page-classifier`.
 *
 * <p>Regla actual (heurística, sin detectores): página sin texto y con
 * cobertura de imagen alta → escaneada (OCR); con texto y cobertura de imagen
 * alta → figura (visión); resto → texto. Las rutas TABLE/DIAGRAM se habilitan
 * cuando el wiring aporte detectores de tabla/diagrama. */
public final class PageClassifier {

  /** Umbral de densidad textual aplicado por esta instancia, 0..1. */
  private final double textDensityThreshold;
  /** Umbral de cobertura de imagen aplicado por esta instancia, 0..1. */
  private final double imageAreaRatioThreshold;

  /** Crea el clasificador con sus umbrales.
   * @param textDensityThreshold densidad textual mínima para considerar que la
   *     página tiene texto propio, 0..1
   * @param imageAreaRatioThreshold cobertura de imagen mínima para considerar
   *     que la imagen domina la página, 0..1 */
  public PageClassifier(double textDensityThreshold, double imageAreaRatioThreshold) {
    if (textDensityThreshold < 0.0 || textDensityThreshold > 1.0) {
      throw new IllegalArgumentException("textDensityThreshold debe estar entre 0 y 1");
    }
    if (imageAreaRatioThreshold < 0.0 || imageAreaRatioThreshold > 1.0) {
      throw new IllegalArgumentException("imageAreaRatioThreshold debe estar entre 0 y 1");
    }
    this.textDensityThreshold = textDensityThreshold;
    this.imageAreaRatioThreshold = imageAreaRatioThreshold;
  }

  /** Clasifica una página y deriva su ruta de extracción.
   * @param evidence evidencia medida de la página
   * @return la clasificación consistente tipo/ruta de la página */
  public PageClassification classify(PageEvidence evidence) {
    if (evidence == null) {
      throw new IllegalArgumentException("evidence es obligatoria");
    }
    return PageClassification.of(evidence.pageIndex(), resolveType(evidence));
  }

  /** Aplica la heurística sobre la evidencia disponible.
   * @param evidence evidencia medida de la página
   * @return el tipo dominante de la página */
  private PageType resolveType(PageEvidence evidence) {
    boolean dominantImage = evidence.imageAreaRatio() >= imageAreaRatioThreshold;
    if (evidence.textDensity() < textDensityThreshold) {
      return dominantImage ? PageType.SCANNED_TEXT : PageType.TEXT;
    }
    return dominantImage ? PageType.FIGURE : PageType.TEXT;
  }
}

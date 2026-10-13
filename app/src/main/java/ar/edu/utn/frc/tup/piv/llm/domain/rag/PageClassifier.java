package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Clasificador heurístico de páginas (HU #3989): decide tipo y ruta desde
 * la evidencia medible. Puro, sin Spring ni PDF; umbrales por construcción.
 * Prioridad: tabla &gt; diagrama &gt; sin texto con imagen (escaneada) &gt;
 * texto con imagen (figura) &gt; texto. */
public final class PageClassifier {

  /** Umbral de densidad textual aplicado por esta instancia, 0..1. */
  private final double textDensityThreshold;
  /** Umbral de cobertura de imagen aplicado por esta instancia, 0..1. */
  private final double imageAreaRatioThreshold;

  /** Crea el clasificador con sus umbrales.
   * @param textDensityThresholdParam densidad textual mínima para considerar que la
   *     página tiene texto propio, 0..1
   * @param imageAreaRatioThresholdParam cobertura de imagen mínima para considerar
   *     que la imagen domina la página, 0..1 */
  public PageClassifier(double textDensityThresholdParam, double imageAreaRatioThresholdParam) {
    if (!Double.isFinite(textDensityThresholdParam)
        || textDensityThresholdParam < 0.0
        || textDensityThresholdParam > 1.0) {
      throw new IllegalArgumentException("textDensityThreshold debe estar entre 0 y 1");
    }
    if (!Double.isFinite(imageAreaRatioThresholdParam)
        || imageAreaRatioThresholdParam < 0.0
        || imageAreaRatioThresholdParam > 1.0) {
      throw new IllegalArgumentException("imageAreaRatioThreshold debe estar entre 0 y 1");
    }
    this.textDensityThreshold = textDensityThresholdParam;
    this.imageAreaRatioThreshold = imageAreaRatioThresholdParam;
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
    // Una escaneada (imagen dominante sin texto) va a OCR aunque un detector de
    // tablas haya marcado cajas: la grilla puede ser un falso positivo de una
    // imagen. Una tabla real tiene texto en sus celdas.
    boolean scanned = dominantImage && evidence.textDensity() < textDensityThreshold;
    if (evidence.hasTables() && !scanned) {
      return PageType.TABLE;
    }
    if (evidence.hasDiagram()) {
      return PageType.DIAGRAM;
    }
    if (evidence.textDensity() < textDensityThreshold) {
      return dominantImage ? PageType.SCANNED_TEXT : PageType.TEXT;
    }
    return dominantImage ? PageType.FIGURE : PageType.TEXT;
  }
}

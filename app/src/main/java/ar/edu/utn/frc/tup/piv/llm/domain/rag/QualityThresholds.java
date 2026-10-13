package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Umbrales de calidad de la ingesta (HU #3989, tarea 3995). Determinísticos y
 * baratos (doc 12 §11): caracteres por página, proporción de no imprimibles y
 * proporción de páginas sin chunks.
 * @param minCharsPerPage caracteres mínimos promedio por página
 * @param maxNonPrintableRatio proporción máxima de caracteres no imprimibles, 0..1
 * @param maxPagesWithoutChunksRatio proporción máxima de páginas sin texto, 0..1 */
public record QualityThresholds(
    int minCharsPerPage, double maxNonPrintableRatio, double maxPagesWithoutChunksRatio) {

  /** Umbrales por defecto. */
  public static final QualityThresholds DEFAULT = new QualityThresholds(100, 0.05, 0.10);

  /** Validación defensiva de rangos. */
  public QualityThresholds {
    if (minCharsPerPage < 0) {
      throw new IllegalArgumentException("minCharsPerPage no puede ser negativo");
    }
    if (!Double.isFinite(maxNonPrintableRatio)
        || maxNonPrintableRatio < 0.0
        || maxNonPrintableRatio > 1.0) {
      throw new IllegalArgumentException("maxNonPrintableRatio debe estar entre 0 y 1");
    }
    if (!Double.isFinite(maxPagesWithoutChunksRatio)
        || maxPagesWithoutChunksRatio < 0.0
        || maxPagesWithoutChunksRatio > 1.0) {
      throw new IllegalArgumentException("maxPagesWithoutChunksRatio debe estar entre 0 y 1");
    }
  }
}

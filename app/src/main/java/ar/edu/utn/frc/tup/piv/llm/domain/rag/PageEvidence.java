package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Evidencia medible de una página para el clasificador (HU #3989).
 * @param pageIndex número de página, 1-based
 * @param textDensity densidad textual, 0..1 (1 = página llena de texto)
 * @param imageAreaRatio proporción del área cubierta por imágenes, 0..1
 * @param hasTables si un detector encontró tablas con líneas en la página
 * @param hasDiagram si un detector encontró un diagrama genuino */
public record PageEvidence(
    int pageIndex,
    double textDensity,
    double imageAreaRatio,
    boolean hasTables,
    boolean hasDiagram) {

  /** Cantidad aproximada de caracteres de una página completa de texto: sirve
   * para normalizar el largo del texto en una densidad comparable 0..1.
   * Es una heurística de techo fijo; si hace falta precisión geométrica real,
   * derivarla en el wiring con PDFBox en lugar de subir este número. */
  static final int FULL_PAGE_TEXT_CHARS = 3000;

  /** Evidencia sin señales de tabla/diagrama: mantiene compatible el
   * constructor de tres argumentos.
   * @param pageIndexParam número de página, 1-based
   * @param textDensityParam densidad textual, 0..1
   * @param imageAreaRatioParam proporción de imagen, 0..1 */
  public PageEvidence(
      int pageIndexParam, double textDensityParam, double imageAreaRatioParam) {
    this(pageIndexParam, textDensityParam, imageAreaRatioParam, false, false);
  }

  /** Construye la evidencia de una página a partir de su texto crudo.
   * @param pageIndex número de página, 1-based
   * @param text texto extraído (puede ser vacío)
   * @param imageAreaRatio proporción del área cubierta por imágenes, 0..1
   * @return la evidencia con la densidad derivada del largo del texto */
  public static PageEvidence fromText(int pageIndex, String text, double imageAreaRatio) {
    return fromText(pageIndex, text, imageAreaRatio, false, false);
  }

  /** @param pageIndex número de página, 1-based
   * @param text texto extraído (puede ser vacío)
   * @param imageAreaRatio proporción del área cubierta por imágenes, 0..1
   * @param hasTables si se detectaron tablas con líneas
   * @param hasDiagram si se detectó un diagrama genuino
   * @return la evidencia con la densidad derivada del largo del texto */
  public static PageEvidence fromText(
      int pageIndex, String text, double imageAreaRatio, boolean hasTables, boolean hasDiagram) {
    String safeText = text == null ? "" : text;
    double density = Math.min(1.0, (double) safeText.length() / FULL_PAGE_TEXT_CHARS);
    return new PageEvidence(pageIndex, density, imageAreaRatio, hasTables, hasDiagram);
  }

  /** Validación defensiva de rango y finitud. */
  public PageEvidence {
    if (pageIndex <= 0) {
      throw new IllegalArgumentException("pageIndex debe ser >= 1");
    }
    if (!Double.isFinite(textDensity) || textDensity < 0.0 || textDensity > 1.0) {
      throw new IllegalArgumentException("textDensity debe estar entre 0 y 1");
    }
    if (!Double.isFinite(imageAreaRatio) || imageAreaRatio < 0.0 || imageAreaRatio > 1.0) {
      throw new IllegalArgumentException("imageAreaRatio debe estar entre 0 y 1");
    }
  }
}

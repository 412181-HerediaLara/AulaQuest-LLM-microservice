package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Evidencia medible de una página que entra al clasificador (HU #3989).
 * Solo datos: sin dependencias de Spring ni de librerías de PDF.
 * @param pageIndex número de página, 1-based
 * @param textDensity densidad textual de la página, 0..1 (1 = página llena de texto)
 * @param imageAreaRatio proporción del área de la página cubierta por imágenes, 0..1 */
public record PageEvidence(int pageIndex, double textDensity, double imageAreaRatio) {

  /** Cantidad aproximada de caracteres de una página completa de texto: sirve
   * para normalizar el largo del texto en una densidad comparable 0..1.
   * ponytail: es una heurística de techo fijo; si hace falta precisión
   * geométrica real (bounding boxes de texto), derivarla en el wiring con
   * PDFBox en lugar de subir este número. */
  static final int FULL_PAGE_TEXT_CHARS = 3000;

  /** Construye la evidencia de una página a partir de su texto crudo.
   * @param pageIndex número de página, 1-based
   * @param text texto extraído de la página (puede ser vacío)
   * @param imageAreaRatio proporción del área cubierta por imágenes, 0..1
   * @return la evidencia con la densidad textual derivada del largo del texto */
  public static PageEvidence fromText(int pageIndex, String text, double imageAreaRatio) {
    String safeText = text == null ? "" : text;
    double density = Math.min(1.0, (double) safeText.length() / FULL_PAGE_TEXT_CHARS);
    return new PageEvidence(pageIndex, density, imageAreaRatio);
  }

  /** Validación defensiva: densidades fuera de rango indicarían un cálculo
   * roto en el llamador. */
  public PageEvidence {
    if (pageIndex < 1) {
      throw new IllegalArgumentException("pageIndex debe ser >= 1");
    }
    if (textDensity < 0.0 || textDensity > 1.0) {
      throw new IllegalArgumentException("textDensity debe estar entre 0 y 1");
    }
    if (imageAreaRatio < 0.0 || imageAreaRatio > 1.0) {
      throw new IllegalArgumentException("imageAreaRatio debe estar entre 0 y 1");
    }
  }
}

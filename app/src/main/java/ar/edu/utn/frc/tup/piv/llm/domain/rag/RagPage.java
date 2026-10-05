package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Página clasificada persistida en `rag_pages` (HU #3989).
 * @param pageNumber número de página, 1-based
 * @param pageType tipo de contenido detectado
 * @param extractionRoute ruta de extracción aplicada
 * @param characterCount caracteres extraídos de la página
 * @param imageAreaRatio proporción del área cubierta por imágenes, 0..1 */
public record RagPage(
    int pageNumber,
    PageType pageType,
    ExtractionRoute extractionRoute,
    int characterCount,
    double imageAreaRatio) {

  /** @param classification clasificación de la página
   * @param characterCount caracteres extraídos de la página
   * @param imageAreaRatio proporción del área cubierta por imágenes
   * @return la página lista para persistir */
  public static RagPage of(
      PageClassification classification, int characterCount, double imageAreaRatio) {
    return new RagPage(
        classification.pageIndex(),
        classification.pageType(),
        classification.extractionRoute(),
        characterCount,
        imageAreaRatio);
  }

  /** Validación defensiva: página, tipo, ruta y rangos son obligatorios. */
  public RagPage {
    if (pageNumber <= 0) {
      throw new IllegalArgumentException("pageNumber debe ser >= 1");
    }
    if (pageType == null || extractionRoute == null) {
      throw new IllegalArgumentException("pageType y extractionRoute son obligatorios");
    }
    if (characterCount < 0) {
      throw new IllegalArgumentException("characterCount no puede ser negativo");
    }
    if (!Double.isFinite(imageAreaRatio) || imageAreaRatio < 0.0 || imageAreaRatio > 1.0) {
      throw new IllegalArgumentException("imageAreaRatio debe estar entre 0 y 1");
    }
  }
}

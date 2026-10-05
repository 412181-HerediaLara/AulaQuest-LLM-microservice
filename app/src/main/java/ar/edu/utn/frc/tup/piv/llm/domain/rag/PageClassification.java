package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Clasificación de una página: tipo dominante y ruta de extracción que le
 * corresponde, siempre consistentes entre sí (la ruta se deriva del tipo).
 * @param pageIndex número de página, 1-based
 * @param pageType tipo de contenido de la página
 * @param extractionRoute ruta de extracción derivada del tipo */
public record PageClassification(
    int pageIndex, PageType pageType, ExtractionRoute extractionRoute) {

  /** Crea la clasificación derivando la ruta del tipo: es la única forma
   * recomendada de construirla.
   * @param pageIndex número de página, 1-based
   * @param pageType tipo de contenido detectado
   * @return la clasificación con su ruta consistente */
  public static PageClassification of(int pageIndex, PageType pageType) {
    // Se valida el nulo ANTES de derivar la ruta: routeFor(null) lanzaría NPE
    // en el switch en vez del IllegalArgumentException que documenta el
    // constructor canónico (inconsistencia detectada en la auditoría).
    if (pageType == null) {
      throw new IllegalArgumentException("pageType y extractionRoute son obligatorios");
    }
    return new PageClassification(pageIndex, pageType, routeFor(pageType));
  }

  /** @param pageType tipo de contenido
   * @return la ruta de extracción que le corresponde al tipo */
  public static ExtractionRoute routeFor(PageType pageType) {
    return switch (pageType) {
      case TEXT -> ExtractionRoute.TEXT;
      case SCANNED_TEXT -> ExtractionRoute.OCR;
      case TABLE -> ExtractionRoute.TABLE_EXTRACTION;
      case FIGURE, DIAGRAM -> ExtractionRoute.VISION;
    };
  }

  /** Impide construir un par tipo/ruta incoherente por el constructor canónico. */
  public PageClassification {
    if (pageIndex <= 0) {
      throw new IllegalArgumentException("pageIndex debe ser >= 1");
    }
    if (pageType == null || extractionRoute == null) {
      throw new IllegalArgumentException("pageType y extractionRoute son obligatorios");
    }
    if (routeFor(pageType) != extractionRoute) {
      throw new IllegalArgumentException(
          "extractionRoute " + extractionRoute + " no corresponde al tipo " + pageType);
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El texto de una página, ya limpiado, junto con las señales medibles que usa
 * el clasificador de páginas (HU #3989).
 * @param pageNumber número de página, 1-based
 * @param text texto de la página ya limpiado
 * @param signals señales para clasificarla: imágenes, tablas, diagramas */
public record ExtractedPage(int pageNumber, String text, PageSignals signals) {

  /** Página sin señales de análisis (enlace, transcripción o texto plano).
   * @param pageNumberParam número de página, 1-based
   * @param textParam texto de la página ya limpiado */
  public ExtractedPage(int pageNumberParam, String textParam) {
    this(pageNumberParam, textParam, PageSignals.NONE);
  }

  /** Constructor defensivo: las señales nunca son nulas.
   * @param pageNumber número de página, 1-based
   * @param text texto de la página
   * @param signals señales de la página */
  public ExtractedPage {
    if (signals == null) {
      signals = PageSignals.NONE;
    }
  }
}

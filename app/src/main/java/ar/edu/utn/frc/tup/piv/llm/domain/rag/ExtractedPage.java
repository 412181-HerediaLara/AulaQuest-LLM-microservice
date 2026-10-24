package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Página extraída con sus señales y, si viene de un repositorio, su origen.
 * @param pageNumber número de página, 1-based
 * @param text texto limpio
 * @param signals señales de clasificación
 * @param sourcePath ruta del archivo, o {@code null}
 * @param sourceRevision commit SHA, o {@code null} */
public record ExtractedPage(
    int pageNumber, String text, PageSignals signals, String sourcePath, String sourceRevision) {

  /** Página sin señales de análisis (enlace, transcripción o texto plano).
   * @param pageNumberParam número de página, 1-based
   * @param textParam texto de la página ya limpiado */
  public ExtractedPage(int pageNumberParam, String textParam) {
    this(pageNumberParam, textParam, PageSignals.NONE, null, null);
  }

  /** Página con señales pero sin metadata de repositorio (PDF, OCR, LINK).
   * @param pageNumberParam número de página, 1-based
   * @param textParam texto de la página ya limpiado
   * @param signalsParam señales de la página */
  public ExtractedPage(int pageNumberParam, String textParam, PageSignals signalsParam) {
    this(pageNumberParam, textParam, signalsParam, null, null);
  }

  /** Constructor defensivo: las señales nunca son nulas.
   * @param pageNumber número de página, 1-based
   * @param text texto de la página
   * @param signals señales de la página
   * @param sourcePath ruta del archivo dentro del repositorio
   * @param sourceRevision commit SHA del repositorio */
  public ExtractedPage {
    if (signals == null) {
      signals = PageSignals.NONE;
    }
  }

  /** @param pageNumberParam número de página, 1-based
   * @param textParam texto de la página
   * @param path ruta del archivo dentro del repositorio
   * @param revision commit SHA del repositorio
   * @return una página con la metadata de origen del repositorio */
  public static ExtractedPage deRepositorio(
      int pageNumberParam, String textParam, String path, String revision) {
    return new ExtractedPage(pageNumberParam, textParam, PageSignals.NONE, path, revision);
  }
}

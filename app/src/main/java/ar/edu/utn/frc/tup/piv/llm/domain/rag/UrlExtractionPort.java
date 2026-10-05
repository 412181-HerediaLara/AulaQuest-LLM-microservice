package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Extraer el texto principal de una URL es un detalle de librería (Jsoup), no
 * una regla de negocio — se aísla detrás de un puerto, igual que
 * {@link DocumentExtractionPort} para PDFBox (HU 4477, T4481). */
public interface UrlExtractionPort {
  /** Descarga la URL (profundidad 0: nunca sigue enlaces) y devuelve solo el
   * texto del contenedor principal, sin menús, publicidad ni pie de página.
   * @param url URL pública de la que extraer el texto
   * @return el texto principal limpio
   * @throws HtmlExtractionException si la descarga falla o el status no es 200 */
  String extractMainText(String url);
}

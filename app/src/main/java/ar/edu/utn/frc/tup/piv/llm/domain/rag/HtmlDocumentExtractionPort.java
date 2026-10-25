package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Extraer el texto de un HTML es un detalle de parser (Jsoup): se aísla
 * detrás de un puerto, igual que Markdown. No ejecuta scripts ni resuelve
 * recursos. */
public interface HtmlDocumentExtractionPort {

  /** @param content bytes del archivo HTML
   * @return las secciones extraídas, en orden; vacío si no hay texto */
  List<ExtractedPage> extract(byte[] content);
}

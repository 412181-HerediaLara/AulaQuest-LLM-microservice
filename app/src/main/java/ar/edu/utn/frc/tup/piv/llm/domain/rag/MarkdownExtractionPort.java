package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Extraer y normalizar Markdown es un detalle de parser (CommonMark), no una
 * regla de negocio: se aísla detrás de un puerto para que `application` no
 * dependa de la librería. */
public interface MarkdownExtractionPort {

  /** @param markdown contenido Markdown completo
   * @param sourcePath ruta del archivo dentro del repositorio, o {@code null}
   * @param sourceRevision commit SHA del repositorio, o {@code null}
   * @return las secciones extraídas, en orden, con su encabezado */
  List<ExtractedPage> extract(String markdown, String sourcePath, String sourceRevision);
}

package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.io.IOException;

/** Extraer texto de un documento es un detalle de librería (ej. Apache Tika), no una
 * regla de negocio — se aísla detrás de un puerto para que `application` no
 * dependa de Tika directamente, mismo principio de puertos/adaptadores que
 * ya usa el AI Gateway (`AGENTS.md` §4.B.5). */
public interface DocumentExtractionPort {
  /** @param documentBytes contenido crudo del documento
   * @return el texto extraído, conservando la paginación
   * @throws IOException si el documento no se puede leer o parsear */
  ExtractedDocument extractTextWithPages(byte[] documentBytes) throws IOException;
}

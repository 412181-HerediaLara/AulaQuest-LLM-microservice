package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.io.IOException;

/** Extraer texto de un documento es un detalle de librería (ej. Apache Tika),
 * no una regla de negocio: se aísla detrás de un puerto para que `application`
 * no dependa de Tika, como ya hace el AI Gateway con sus proveedores. */
public interface DocumentExtractionPort {
  /** @param documentBytes contenido crudo del documento
   * @return el texto extraído, conservando la paginación
   * @throws IOException si el documento no se puede leer o parsear */
  ExtractedDocument extractTextWithPages(byte[] documentBytes) throws IOException;

  /** @param documentBytes contenido crudo del documento
   * @return el tipo MIME detectado por contenido, o {@code null} si no se sabe */
  default String detectMediaType(byte[] documentBytes) {
    return null;
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Un material de imagen se cita como figura (contrato v1.3.0): guarda la imagen
 * y marca sus chunks con {@code page_type = FIGURE} y su referencia. La
 * clasificación visual sólo cubría el PDF; esto la extiende a imágenes sueltas. */
final class RagImageFigureIndexer {

  /** Diagnóstico del guardado de la imagen. */
  private static final Logger LOG = LoggerFactory.getLogger(RagImageFigureIndexer.class);

  /** Clase de utilidades: no se instancia. */
  private RagImageFigureIndexer() {
    // sin instancias
  }

  /** @param storage almacenamiento de las imágenes de material
   * @param documentId documento dueño
   * @param mediaType tipo declarado del material, o {@code null}
   * @param bytes contenido de la imagen, o {@code null}
   * @param chunks fragmentos ya creados, reemplazados in situ */
  static void classify(
      ObjectStoragePort storage, UUID documentId, String mediaType, byte[] bytes,
      List<DocumentChunk> chunks) {
    if (!SupportedMediaTypes.isImage(mediaType)) {
      return;
    }
    String imageRef = store(storage, documentId, bytes, format(mediaType));
    for (int index = 0; index < chunks.size(); index++) {
      chunks.set(index, chunks.get(index).conClasificacion(PageType.FIGURE.name(), imageRef));
    }
  }

  /** @param storage almacenamiento de las imágenes
   * @param documentId documento dueño
   * @param bytes contenido de la imagen, o {@code null}
   * @param format extensión del formato
   * @return la referencia guardada, o {@code null} si no se persistió */
  private static String store(
      ObjectStoragePort storage, UUID documentId, byte[] bytes, String format) {
    if (bytes == null || bytes.length == 0) {
      return null;
    }
    try {
      return storage.put(bytes, "figure/" + documentId + "/image." + format).orElse(null);
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo guardar la imagen del material [documentId={}]", documentId, failure);
      return null;
    }
  }

  /** @param mediaType tipo declarado del material, o {@code null}
   * @return la extensión del formato (png por defecto) */
  private static String format(String mediaType) {
    if (mediaType == null) {
      return "png";
    }
    int slash = mediaType.lastIndexOf('/');
    return slash >= 0 && slash + 1 < mediaType.length()
        ? mediaType.substring(slash + 1)
        : "png";
  }
}

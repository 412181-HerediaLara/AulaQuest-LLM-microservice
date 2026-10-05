package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Construye los chunks visuales de un PDF (HU #3989): diagramas decodificados,
 * tablas con líneas y texto OCR de páginas escaneadas. Colaborador de
 * {@link RagIngestionService}, del que se extrajo para mantener la cohesión. */
final class RagVisualIndexer {

  /** Diagnóstico de detecciones fallidas. */
  private static final Logger LOG = LoggerFactory.getLogger(RagVisualIndexer.class);

  /** Detector/decodificador determinístico de figuras del PDF. */
  private final DiagramDetectionPort diagramDetector;
  /** Vectorización del contenido de los chunks visuales. */
  private final EmbeddingInvocationService embeddings;
  /** Extracción de tablas con líneas. */
  private final TableExtractionPort tableExtraction;
  /** Reconocimiento de texto de páginas escaneadas. */
  private final OcrPort ocr;
  /** Almacenamiento de las imágenes extraídas (HU #3989, tarea 3994). */
  private final ObjectStoragePort objectStorage;
  /** Timeout aplicado a la generación de embeddings. */
  private final Duration embeddingTimeout;

  /** @param diagramDetectorParam detector de figuras del PDF
   * @param embeddingsParam vectorización del contenido
   * @param tableExtractionParam extracción de tablas
   * @param ocrParam reconocimiento de texto de escaneadas
   * @param objectStorageParam almacenamiento de imágenes
   * @param embeddingTimeoutParam timeout de embeddings */
  RagVisualIndexer(
      DiagramDetectionPort diagramDetectorParam,
      EmbeddingInvocationService embeddingsParam,
      TableExtractionPort tableExtractionParam,
      OcrPort ocrParam,
      ObjectStoragePort objectStorageParam,
      Duration embeddingTimeoutParam) {
    this.diagramDetector = diagramDetectorParam;
    this.embeddings = embeddingsParam;
    this.tableExtraction = tableExtractionParam;
    this.ocr = ocrParam;
    this.objectStorage = objectStorageParam;
    this.embeddingTimeout = embeddingTimeoutParam;
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId id del documento en proceso de subida
   * @param fileName nombre del archivo
   * @param bytes contenido del PDF
   * @param chunks lista a la que se agregan los diagramas
   * @return las páginas con diagrama genuino decodificado */
  Set<Integer> appendDiagramChunks(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      byte[] bytes,
      List<DocumentChunk> chunks) {
    Set<Integer> diagramPages = new HashSet<>();
    try {
      List<ImageDetection> images = diagramDetector.detectImages(bytes);
      for (ImageDetection image : images) {
        DiagramDecodeResult decoded = diagramDetector.decodeDiagram(bytes, image.imageIndex());
        if (!isUnknown(decoded)) {
          diagramPages.add(decoded.pageNumber());
          chunks.add(
              DocumentChunk.nuevo(
                      courseCohortId,
                      documentId,
                      fileName,
                      decoded.pageNumber(),
                      chunks.size(),
                      diagramChunkContent(fileName, decoded))
                  .conClasificacion(PageType.DIAGRAM.name(), storeFigure(documentId, image)));
        }
      }
    } catch (RuntimeException ignored) {
      LOG.warn("Detección de diagramas fallida; la ingesta continúa sin ellos");
    }
    return diagramPages;
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId id del documento en proceso
   * @param fileName nombre del material
   * @param bytes contenido del PDF
   * @param chunks lista a la que se agregan las tablas */
  void appendTableChunks(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      byte[] bytes,
      List<DocumentChunk> chunks) {
    try {
      for (ExtractedTable table : tableExtraction.extract(bytes)) {
        chunks.add(
            DocumentChunk.nuevo(
                    courseCohortId,
                    documentId,
                    fileName,
                    table.pageNumber(),
                    chunks.size(),
                    "[Fuente: \"" + fileName + "\" | Pág. " + table.pageNumber() + " | Tabla]\n"
                        + table.markdown())
                .conClasificacion(PageType.TABLE.name(), null));
      }
    } catch (RuntimeException ignored) {
      LOG.warn("Extracción de tablas fallida; la ingesta continúa sin ellas");
    }
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentId id del documento en proceso
   * @param fileName nombre del material
   * @param bytes contenido del PDF
   * @param classified páginas clasificadas del documento
   * @param chunks lista a la que se agregan los textos OCR */
  void appendOcrChunks(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      byte[] bytes,
      List<RagPage> classified,
      List<DocumentChunk> chunks) {
    for (RagPage page : classified) {
      if (page.pageType() != PageType.SCANNED_TEXT) {
        continue;
      }
      ocr.recognize(bytes, page.pageNumber())
          .ifPresent(
              text ->
                  chunks.add(
                      DocumentChunk.nuevo(
                              courseCohortId,
                              documentId,
                              fileName,
                              page.pageNumber(),
                              chunks.size(),
                              "[Fuente: \""
                                  + fileName
                                  + "\" | Pág. "
                                  + page.pageNumber()
                                  + " | OCR]\n"
                                  + text)
                          .conClasificacion(PageType.SCANNED_TEXT.name(), null)));
    }
  }

  /** @param pages páginas extraídas, en orden
   * @param diagramPages páginas con diagrama detectado
   * @return las páginas con la señal de diagrama aplicada */
  List<ExtractedPage> withDiagramSignal(
      List<ExtractedPage> pages, Set<Integer> diagramPages) {
    if (diagramPages.isEmpty()) {
      return pages;
    }
    List<ExtractedPage> enriched = new java.util.ArrayList<>(pages.size());
    for (ExtractedPage page : pages) {
      PageSignals signals = page.signals();
      if (diagramPages.contains(page.pageNumber())) {
        enriched.add(
            new ExtractedPage(
                page.pageNumber(),
                page.text(),
                new PageSignals(signals.imageAreaRatio(), signals.hasTables(), true)));
      } else {
        enriched.add(page);
      }
    }
    return enriched;
  }

  /** @param content texto del chunk a vectorizar
   * @return el embedding, o {@code null} si la generación falló */
  EmbeddingResult embedSafely(String content) {
    try {
      return embeddings.embed(content, embeddingTimeout);
    } catch (RuntimeException failure) {
      return null;
    }
  }

  /** @param fileName nombre del material
   * @param result diagrama decodificado
   * @return el contenido textual del chunk del diagrama */
  String diagramChunkContent(String fileName, DiagramDecodeResult result) {
    return String.format(
        "[Fuente: \"%s\" | Pág. %d | Figura/Diagrama: %s]%nTipo:"
            + " %s%n%nInterpretación:%n%s%n%nEstructura:%n```mermaid%n%s%n```",
        fileName,
        result.pageNumber(),
        result.classification().tituloDetectado(),
        result.classification().tipoDiagrama(),
        result.interpretacion() != null ? result.interpretacion() : "",
        result.mermaidCode() != null ? result.mermaidCode() : "");
  }

  private static boolean isUnknown(DiagramDecodeResult decoded) {
    return DiagramDecodeResult.TIPO_DESCONOCIDO.equalsIgnoreCase(
        decoded.classification().tipoDiagrama());
  }

  /** Guarda la imagen de la figura y devuelve su referencia (HU #3989/3994).
   * @param documentId documento dueño
   * @param image imagen detectada, con su contenido en base64
   * @return la referencia del objeto, o una clave lógica si no se pudo guardar */
  private String storeFigure(UUID documentId, ImageDetection image) {
    String key =
        "figure/" + documentId + "/" + image.imageIndex() + "." + safeFormat(image.format());
    if (image.base64Data() == null || image.base64Data().isBlank()) {
      return key;
    }
    try {
      byte[] bytes = java.util.Base64.getDecoder().decode(image.base64Data());
      return objectStorage.put(bytes, key).orElse(key);
    } catch (IllegalArgumentException badBase64) {
      return key;
    }
  }

  private static String safeFormat(String format) {
    return format == null || format.isBlank() ? "png" : format;
  }
}

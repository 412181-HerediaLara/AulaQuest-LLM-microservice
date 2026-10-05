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
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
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
  /** Divide el texto OCR y de tablas respetando el tamaño de chunk configurado. */
  private final TextChunker chunker;
  /** Timeout aplicado a la generación de embeddings. */
  private final Duration embeddingTimeout;

  /** @param diagramDetectorParam detector de figuras del PDF
   * @param embeddingsParam vectorización del contenido
   * @param portsParam extracción de tablas, OCR y almacenamiento
   * @param chunkerParam segmenta el texto OCR y de tablas
   * @param embeddingTimeoutParam timeout de embeddings */
  RagVisualIndexer(
      DiagramDetectionPort diagramDetectorParam,
      EmbeddingInvocationService embeddingsParam,
      VisualPorts portsParam,
      TextChunker chunkerParam,
      Duration embeddingTimeoutParam) {
    this.diagramDetector = diagramDetectorParam;
    this.embeddings = embeddingsParam;
    this.tableExtraction = portsParam.tableExtraction();
    this.ocr = portsParam.ocr();
    this.objectStorage = portsParam.objectStorage();
    this.chunker = chunkerParam;
    this.embeddingTimeout = embeddingTimeoutParam;
  }

  /** Puertos de procesamiento visual del PDF (HU #3989).
   * @param tableExtraction extracción de tablas con líneas
   * @param ocr reconocimiento de texto de páginas escaneadas
   * @param objectStorage almacenamiento de las imágenes extraídas */
  record VisualPorts(
      TableExtractionPort tableExtraction, OcrPort ocr, ObjectStoragePort objectStorage) { }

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
    } catch (RuntimeException failure) {
      LOG.warn("Detección de diagramas fallida; la ingesta continúa sin ellos", failure);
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
        appendTableChunk(courseCohortId, documentId, fileName, table, chunks);
      }
    } catch (RuntimeException failure) {
      LOG.warn("Extracción de tablas fallida; la ingesta continúa sin ellas", failure);
    }
  }

  private void appendTableChunk(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      ExtractedTable table,
      List<DocumentChunk> chunks) {
    addSplitChunks(
        new VisualChunkTarget(
            courseCohortId,
            documentId,
            fileName,
            table.pageNumber(),
            "[Fuente: \"" + fileName + "\" | Pág. " + table.pageNumber() + " | Tabla]\n"
                + table.markdown(),
            new ChunkClassification(PageType.TABLE.name(), null)),
        chunks);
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
                  appendOcrChunk(courseCohortId, documentId, fileName, page, text, chunks));
    }
  }

  private void appendOcrChunk(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      RagPage page,
      String text,
      List<DocumentChunk> chunks) {
    addSplitChunks(
        new VisualChunkTarget(
            courseCohortId,
            documentId,
            fileName,
            page.pageNumber(),
            "[Fuente: \"" + fileName + "\" | Pág. " + page.pageNumber() + " | OCR]\n" + text,
            new ChunkClassification(PageType.SCANNED_TEXT.name(), null)),
        chunks);
  }

  /** Agrega el texto de una página visual fragmentado con el {@link TextChunker};
   * si es más corto que el mínimo y se descartaría, se conserva como un chunk.
   * @param target identidad, contenido y clasificación del chunk
   * @param chunks lista a la que se agregan los fragmentos */
  private void addSplitChunks(VisualChunkTarget target, List<DocumentChunk> chunks) {
    List<DocumentChunk> pieces =
        chunker.createChunks(
            target.courseCohortId(),
            target.documentId(),
            target.fileName(),
            List.of(new ExtractedPage(target.pageNumber(), target.text())));
    if (pieces.isEmpty()) {
      chunks.add(
          DocumentChunk.nuevo(
                  target.courseCohortId(),
                  target.documentId(),
                  target.fileName(),
                  target.pageNumber(),
                  chunks.size(),
                  target.text())
              .conClasificacion(target.pageType(), target.imageRef()));
      return;
    }
    for (DocumentChunk piece : pieces) {
      chunks.add(
          DocumentChunk.nuevo(
                  target.courseCohortId(),
                  target.documentId(),
                  target.fileName(),
                  target.pageNumber(),
                  chunks.size(),
                  piece.contentText())
              .conClasificacion(target.pageType(), target.imageRef()));
    }
  }

  /** Clasificación de un chunk visual (tipo de página e imagen de origen).
   * @param pageType tipo de página de origen
   * @param imageRef referencia a la imagen, o {@code null} */
  private record ChunkClassification(String pageType, String imageRef) { }

  /** @param courseCohortId cohorte propietaria
   * @param documentId documento dueño
   * @param fileName nombre del material
   * @param pageNumber página de origen
   * @param text texto a fragmentar e indexar
   * @param classification tipo e imagen del chunk */
  private record VisualChunkTarget(
      UUID courseCohortId,
      UUID documentId,
      String fileName,
      int pageNumber,
      String text,
      ChunkClassification classification) {
    String pageType() {
      return classification.pageType();
    }

    String imageRef() {
      return classification.imageRef();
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
   * @return la referencia del objeto guardado, o {@code null} si no se persistió */
  private String storeFigure(UUID documentId, ImageDetection image) {
    if (image.base64Data() == null || image.base64Data().isBlank()) {
      return null;
    }
    String key =
        "figure/" + documentId + "/" + image.imageIndex() + "." + safeFormat(image.format());
    try {
      byte[] bytes = java.util.Base64.getDecoder().decode(image.base64Data());
      return objectStorage.put(bytes, key).orElse(null);
    } catch (IllegalArgumentException badBase64) {
      return null;
    }
  }

  private static String safeFormat(String format) {
    return format == null || format.isBlank() ? "png" : format;
  }
}

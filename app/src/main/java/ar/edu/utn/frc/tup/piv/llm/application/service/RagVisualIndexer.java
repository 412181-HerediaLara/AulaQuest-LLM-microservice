package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CodeBlocks;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Construye los chunks visuales de un PDF (HU #3989): diagramas decodificados,
 * tablas con líneas y texto OCR de páginas escaneadas. Colaborador de
 * {@link RagIngestionService}, del que se extrajo para mantener la cohesión.
 * Las tres etapas son locales y determinísticas (PDFBox y Tess4J): no invocan
 * el AI Gateway, por eso siguen disponibles en una cohorte sin IA. El único
 * modelo que participa de la ingesta es el embedding de los chunks. */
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
  /** Presupuesto de tiempo del OCR de un documento, en nanosegundos. Un valor no
   * positivo lo deja sin tope. */
  private final long maxOcrNanos;
  /** Métricas de observabilidad del RAG (HU #4008/#3989). */
  private final RagMetrics metrics;

  /** Construcción y deduplicación de los chunks de diagramas (SDD 09, D3-D5). */
  private final DiagramChunkFactory diagramChunks;

  /** Timeouts de las fases costosas del indexado visual.
   * @param embedding timeout de la generación de embeddings
   * @param maxOcr tope de tiempo del OCR por documento; no positivo lo deja sin
   *     tope */
  record Timeouts(Duration embedding, Duration maxOcr) { }

  /** Colaboradores de extracción y almacenamiento del indexado visual.
   * @param diagramDetector detector/decodificador de figuras del PDF
   * @param embeddings vectorización del contenido
   * @param tableExtraction extracción de tablas
   * @param ocr reconocimiento de texto de escaneadas
   * @param objectStorage almacenamiento de las imágenes extraídas */
  record Ports(
      DiagramDetectionPort diagramDetector,
      EmbeddingInvocationService embeddings,
      TableExtractionPort tableExtraction,
      OcrPort ocr,
      ObjectStoragePort objectStorage) { }

  /** Identidad del material del que se extrae un fragmento visual.
   * @param courseCohortId cohorte propietaria
   * @param documentId documento dueño
   * @param fileName nombre del material */
  record Source(UUID courseCohortId, UUID documentId, String fileName) { }

  /** @param ports colaboradores de extracción y almacenamiento
   * @param chunkerParam segmenta el texto OCR y de tablas
   * @param timeoutsParam timeouts de embeddings y del OCR
   * @param metricsParam métricas de observabilidad */
  RagVisualIndexer(
      Ports ports, TextChunker chunkerParam, Timeouts timeoutsParam, RagMetrics metricsParam) {
    this.diagramDetector = ports.diagramDetector();
    this.embeddings = ports.embeddings();
    this.tableExtraction = ports.tableExtraction();
    this.ocr = ports.ocr();
    this.objectStorage = ports.objectStorage();
    this.chunker = chunkerParam;
    this.embeddingTimeout = timeoutsParam.embedding();
    this.maxOcrNanos = timeoutsParam.maxOcr() == null ? 0L : timeoutsParam.maxOcr().toNanos();
    this.metrics = metricsParam == null ? new RagMetrics() : metricsParam;
    this.diagramChunks = new DiagramChunkFactory(this.chunker, this.metrics);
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
    return AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, courseCohortId, null),
        () -> {
          Set<Integer> diagramPages = new HashSet<>();
          Map<UUID, String> figureTitles = new HashMap<>();
          Source source = new Source(courseCohortId, documentId, fileName);
          try {
            List<ImageDetection> images = diagramDetector.detectImages(bytes);
            for (ImageDetection image : images) {
              DiagramDecodeResult decoded = diagramDetector.decodeDiagram(bytes, image.imageIndex());
              if (!isUnknown(decoded)) {
                diagramPages.add(decoded.pageNumber());
                diagramChunks.append(
                    source, decoded, storeFigure(documentId, image), figureTitles, chunks);
              }
            }
          } catch (RuntimeException failure) {
            LOG.warn("Detección de diagramas fallida; la ingesta continúa sin ellos", failure);
          }
          return diagramPages;
        });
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
    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, courseCohortId, null),
        () -> {
          Source source = new Source(courseCohortId, documentId, fileName);
          try {
            for (ExtractedTable table : tableExtraction.extract(bytes)) {
              addSplitChunks(
                  source, table.pageNumber(), table.markdown(), PageType.TABLE.name(), chunks);
            }
          } catch (RuntimeException failure) {
            LOG.warn("Extracción de tablas fallida; la ingesta continúa sin ellas", failure);
          }
          return null;
        });
  }

  /** @param source cohorte, documento y nombre del material
   * @param bytes contenido del PDF
   * @param classified páginas clasificadas del documento
   * @param chunks lista a la que se agregan los textos OCR
   * @return {@code true} si quedaron páginas escaneadas sin reconocer (por
   *     presupuesto agotado o por OCR no disponible) */
  boolean appendOcrChunks(
      Source source, byte[] bytes, List<RagPage> classified, List<DocumentChunk> chunks) {
    return AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, source.courseCohortId(), null),
        () -> appendOcrChunksInScope(source, bytes, classified, chunks));
  }

  /** @param source cohorte, documento y nombre del material
   * @param bytes contenido del PDF
   * @param classified páginas clasificadas del documento
   * @param chunks lista a la que se agregan los textos OCR
   * @return {@code true} si quedaron páginas escaneadas sin reconocer */
  private boolean appendOcrChunksInScope(
      Source source, byte[] bytes, List<RagPage> classified, List<DocumentChunk> chunks) {
    // Sin páginas escaneadas el OCR no aporta nada: ni se invoca ni se reporta
    // su
    // indisponibilidad (un PDF 100 % texto nativo no debe contar).
    boolean hasScannedPages =
        classified.stream().anyMatch(page -> page.pageType() == PageType.SCANNED_TEXT);
    if (!hasScannedPages) {
      return false;
    }
    if (ocr.isEnabled() && !ocr.available()) {
      // OCR habilitado pero sin tessdata: las escaneadas quedan sin texto. Se
      // reporta una vez por documento y se marca el resultado incompleto, sin
      // invocar el nativo.
      metrics.recordOcrUnavailable(ocr.unavailableReason());
      LOG.warn(
          "OCR habilitado pero no disponible; se omiten las escaneadas [documentId={}]",
          source.documentId());
      return true;
    }
    long start = System.nanoTime();
    boolean truncated = false;
    for (RagPage page : classified) {
      if (page.pageType() != PageType.SCANNED_TEXT) {
        continue;
      }
      // Tope de tiempo por documento: el OCR es la fase dominante y un PDF
      // patológico (muchas escaneadas) dejaría al worker ocupado sin fin. Al
      // agotarse el presupuesto se deja de reconocer; las páginas restantes
      // quedan sin texto y la evaluación de calidad las considera.
      // B2: además del corte entre páginas, la propia página se acota con el
      // presupuesto restante para que una escaneada lenta no se pase del tope.
      Optional<Duration> budget = remainingOcrBudget(start);
      if (budget.isPresent() && budget.get().isZero()) {
        LOG.warn(
            "Presupuesto de OCR agotado; se omiten las escaneadas restantes [documentId={},"
                + " page={}]",
            source.documentId(),
            page.pageNumber());
        truncated = true;
        break;
      }
      Optional<String> recognized = ocr.recognize(bytes, page.pageNumber(), budget.orElse(null));
      recognized.ifPresent(
          text ->
              addSplitChunks(
                  source,
                  page.pageNumber(),
                  text,
                  PageType.SCANNED_TEXT.name(),
                  chunks));
      // Una página sin texto que consumió el presupuesto restante venció por
      // timeout dentro del OCR: queda sin texto igual que las omitidas, y el
      // reporte de calidad debe marcarse incompleto (B1).
      if (recognized.isEmpty() && budgetExhausted(System.nanoTime() - start)) {
        LOG.warn(
            "Presupuesto de OCR agotado dentro de la página [documentId={}, page={}]",
            source.documentId(),
            page.pageNumber());
        truncated = true;
        break;
      }
    }
    if (truncated) {
      metrics.recordOcrTruncated();
    }
    return truncated;
  }

  /** @param startNanos instante de inicio del OCR del documento
   * @return el presupuesto restante: vacío si el OCR no tiene tope, {@code ZERO}
   *     si ya se agotó, o el plazo que queda. {@code ZERO} no se pasa a
   *     {@code OcrBudget}, que lo interpreta como "sin tope". */
  Optional<Duration> remainingOcrBudget(long startNanos) {
    if (maxOcrNanos <= 0) {
      return Optional.empty();
    }
    long remaining = maxOcrNanos - (System.nanoTime() - startNanos);
    return Optional.of(remaining <= 0 ? Duration.ZERO : Duration.ofNanos(remaining));
  }

  /** @param elapsedNanos tiempo transcurrido del OCR en el documento
   * @return {@code true} si el presupuesto configurado ya se agotó */
  boolean budgetExhausted(long elapsedNanos) {
    return maxOcrNanos > 0 && elapsedNanos >= maxOcrNanos;
  }

  /** Fragmenta y agrega el texto visual con el encabezado de cita en cada pieza.
   * @param source cohorte, documento y nombre del material
   * @param pageNumber página de origen
   * @param text texto a fragmentar e indexar
   * @param pageType tipo de página de origen
   * @param chunks lista a la que se agregan los fragmentos */
  private void addSplitChunks(
      Source source,
      int pageNumber,
      String text,
      String pageType,
      List<DocumentChunk> chunks) {
    // El encabezado [Fuente: ...] ya no viaja dentro del content (SDD 09, D3):
    // el nombre del documento y la página están en el chunk y el prompt los
    // arma en AgentPromptBuilder. Así cada pieza respeta el tamaño de chunk.
    TextChunker.ChunkingResult chunking =
        chunker.createChunksDetailed(
            source.courseCohortId(),
            source.documentId(),
            source.fileName(),
            List.of(new ExtractedPage(pageNumber, text)),
            pageType);
    metrics.recordTablesWithoutProse(chunking.discardedTableWithoutProse());
    metrics.recordFiguresWithoutProse(chunking.discardedFigureWithoutText());
    List<DocumentChunk> pieces = chunking.chunks();
    if (pieces.isEmpty()) {
      // Si el saneado descartó por tabla/figura sin prosa, el fallback no debe
      // reinsertar exactamente lo que se quiso descartar (SDD 09, D7).
      if (chunking.discardedTableWithoutProse() > 0 || chunking.discardedFigureWithoutText() > 0) {
        return;
      }
      String fallback = CodeBlocks.withoutCode(text);
      if (fallback == null || fallback.isBlank()) {
        return;
      }
      chunks.add(
          DocumentChunk.nuevo(
                  source.courseCohortId(),
                  source.documentId(),
                  source.fileName(),
                  pageNumber,
                  chunks.size(),
                  fallback)
              .conClasificacion(pageType, null));
      return;
    }
    for (DocumentChunk piece : pieces) {
      chunks.add(
          DocumentChunk.nuevo(
                  source.courseCohortId(),
                  source.documentId(),
                  source.fileName(),
                  pageNumber,
                  chunks.size(),
                  piece.contentText())
              .conClasificacion(pageType, null));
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

  /** @param courseCohortId cohorte a la que se atribuye el embedding
   * @param content texto del chunk a vectorizar
   * @return el embedding, o {@code null} si la generación falló */
  EmbeddingResult embedSafely(UUID courseCohortId, String content) {
    return AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, courseCohortId, null),
        () -> embedSafely(content));
  }

  /** @param result diagrama decodificado
   * @return el contenido textual del chunk del diagrama, sin encabezado de
   *     fuente (SDD 09, D3) */
  String diagramChunkContent(DiagramDecodeResult result) {
    return diagramChunks.content(result);
  }

  private static boolean isUnknown(DiagramDecodeResult decoded) {
    return DiagramDecodeResult.TIPO_DESCONOCIDO.equalsIgnoreCase(
        decoded.classification().tipoDiagrama());
  }

  /** Delega la clasificación de un material de imagen como figura (v1.3.0).
   * @param source cohorte, documento y nombre del material
   * @param mediaType tipo declarado del material, o {@code null}
   * @param bytes contenido de la imagen, o {@code null}
   * @param chunks fragmentos ya creados, reemplazados in situ */
  void classifyImageChunks(
      Source source, String mediaType, byte[] bytes, List<DocumentChunk> chunks) {
    RagImageFigureIndexer.classify(objectStorage, source.documentId(), mediaType, bytes, chunks);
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

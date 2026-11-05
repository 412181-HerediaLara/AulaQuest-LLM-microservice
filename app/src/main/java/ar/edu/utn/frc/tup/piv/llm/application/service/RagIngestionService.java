package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagDocumentIngestionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityEvaluator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFileName;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

/** Casos de uso de `/api/llm/rag/documents/**` (EP-09): sube y procesa un
 * documento (texto, chunking, detección/decodificación de diagramas, embeddings)
 * e indexa en {@link VectorStorePort}. Portado de
 * `RagController.processAndIndexPdf`, separando la orquestación (acá) de
 * la extracción/decodificación (puertos hacia `infrastructure`). */
@Service
public class RagIngestionService {
  /** Registro de fragmentos marcados en la ingesta (sin su contenido). */
  private static final Logger LOG = LoggerFactory.getLogger(RagIngestionService.class);
  /** Fragmentos por llamada de embeddings: un lote fallido deja pendientes solo
   * esos fragmentos, no el documento entero (#3947). */
  static final int EMBEDDING_LOT_SIZE = 16;

  /** Longitud del extracto de preview guardado con el documento. */
  private static final int PREVIEW_LENGTH = 250;
  /** Nombre de operación usado para idempotencia. */
  private static final String OPERATION = "rag.document.upload";
  /** Nombre del documento de demostración PRD cargado por {@link #uploadSample}. */
  private static final String SAMPLE_PDF_NAME = "PRD-Plataforma-Gamificada-TP.pdf";
  /** Carpeta donde vive el documento de demostración en cada ubicación candidata. */
  private static final String SAMPLE_PDF_FOLDER = "fuentes";
  /** Etiqueta de origen usada en las métricas de ingesta de archivos. */
  private static final String METRIC_SOURCE_FILE = "file";
  /** Estado histórico de indexar un diagrama de una fuente inexistente. */
  private static final int HTTP_UNPROCESSABLE = 422;

  /** Extrae texto y páginas del documento subido. */
  private final DocumentExtractionPort textExtractor;
  /** Detecta y decodifica diagramas/imágenes dentro del documento. */
  private final DiagramDetectionPort diagramDetector;
  /** Construye los chunks visuales: diagramas, tablas y OCR (HU #3989). */
  private final RagVisualIndexer visualIndexer;
  /** Almacén de indexación configurable (vectores y/o léxico). */
  private final MaterialIndexPort materialIndex;
  /** Mismas reglas que la consulta del alumno, aplicadas al material para
   * marcar fragmentos con patrones de instrucción (#3960). */
  private final InputGuard inputGuard = new InputGuard();
  /** Repositorio de documentos RAG. */
  private final RagDocumentIngestionPort documents;
  /** Vectorización de los chunks del documento. */
  private final EmbeddingInvocationService embeddings;
  /** Repositorio de idempotencia, para no duplicar la subida en reintentos. */
  private final VerificationIdempotencyPort idempotency;
  /** Mapper Jackson usado para persistir/leer el payload idempotente. */
  private final ObjectMapper mapper;
  /** Divide el texto extraído en fragmentos indexables. */
  private final TextChunker chunker;
  /** Valida tamaño/formato del documento subido. */
  private final DocumentUploadValidator uploadValidator;
  /** Clasifica y persiste las páginas del material subido (HU #3989). */
  private final PageClassificationService pageClassification;
  /** Evalúa y persiste la calidad de la ingesta (HU #3989). */
  private final RagQualityService quality;
  /** Métricas de observabilidad RAG (#4009). */
  private final RagMetrics metrics;
  /** Tamaño máximo permitido del documento, en bytes. */
  private final long maxUploadBytes;
  /** Timeout aplicado a la generación de embeddings de los chunks. */
  private final Duration embeddingTimeout;
  /** Guarda de modo de IA por cohorte. */
  private final CourseAiGuard guard;
  /** Fases cortas y replay durable de la subida. */
  private final RagUploadExecution execution;

  /** @param textExtractor extrae texto y páginas del documento
   * @param diagramDetector detecta y decodifica diagramas/imágenes del documento
   * @param tableExtraction extrae tablas con líneas del PDF (#3989)
   * @param ocr reconoce texto de páginas escaneadas (#3989)
   * @param objectStorage almacena las imágenes extraídas (#3989) */
  public record DocumentProcessing(
      DocumentExtractionPort textExtractor,
      DiagramDetectionPort diagramDetector,
      ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort tableExtraction,
      ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort ocr,
      ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort objectStorage) { }

  /** Límites de la subida, tunables por configuración.
   * @param maxUploadBytes tamaño máximo permitido del documento, en bytes
   * @param embeddingTimeoutMs timeout de generación de embeddings
   * @param maxProcessingMs tope de tiempo del OCR por documento, en milisegundos */
  public record Limits(long maxUploadBytes, long embeddingTimeoutMs, long maxProcessingMs) { }

  /** Idempotencia de la subida: repositorio y el mapper de su payload,
   * siempre usados juntos.
   * @param idempotency repositorio de idempotencia
   * @param mapper mapper Jackson para el payload idempotente */
  public record IdempotentUpload(VerificationIdempotencyPort idempotency, ObjectMapper mapper) { }

  /** @param materialIndex indexación configurable (vectores y/o léxico)
   * @param documents repositorio de documentos RAG
   * @param embeddings vectorización de los chunks
   * @param chunker divide el texto extraído en fragmentos indexables
   * @param postProcessing clasificación de páginas y calidad */
  public record Indexing(
      MaterialIndexPort materialIndex,
      RagDocumentIngestionPort documents,
      EmbeddingInvocationService embeddings,
      TextChunker chunker,
      PostProcessing postProcessing) {

    /** @param vectorStoreParam almacén vectorial de indexación
     * @param documentsParam repositorio de documentos RAG
     * @param embeddingsParam vectorización de los chunks
     * @param chunkerParam divide el texto extraído en fragmentos indexables
     * @param postProcessingParam clasificación de páginas y calidad */
    public Indexing(
        VectorStorePort vectorStoreParam,
        RagDocumentIngestionPort documentsParam,
        EmbeddingInvocationService embeddingsParam,
        TextChunker chunkerParam,
        PostProcessing postProcessingParam) {
      this(
          MaterialIndexPort.vectorsOnly(vectorStoreParam),
          documentsParam,
          embeddingsParam,
          chunkerParam,
          postProcessingParam);
    }

    /** @param vectorStoreParam almacén vectorial de indexación
     * @param documentsParam repositorio de documentos RAG
     * @param embeddingsParam vectorización de los chunks
     * @param chunkerParam divide el texto extraído en fragmentos indexables
     * @param pageClassificationParam clasifica y persiste las páginas
     * @param qualityParam evalúa y persiste la calidad */
    public Indexing(
        VectorStorePort vectorStoreParam,
        RagDocumentIngestionPort documentsParam,
        EmbeddingInvocationService embeddingsParam,
        TextChunker chunkerParam,
        PageClassificationService pageClassificationParam,
        RagQualityService qualityParam) {
      this(
          MaterialIndexPort.vectorsOnly(vectorStoreParam),
          documentsParam,
          embeddingsParam,
          chunkerParam,
          new PostProcessing(pageClassificationParam, qualityParam));
    }
  }

  /** Post-proceso del material tras indexarlo (HU #3989, #4008).
   * @param pageClassification clasifica y persiste las páginas
   * @param quality evalúa y persiste la calidad
   * @param metrics métricas de observabilidad RAG */
  public record PostProcessing(
      PageClassificationService pageClassification,
      RagQualityService quality,
      RagMetrics metrics) {

    /** Compatibilidad sin métricas explícitas.
     * @param pageClassificationParam clasifica y persiste las páginas
     * @param qualityParam evalúa y persiste la calidad */
    public PostProcessing(
        PageClassificationService pageClassificationParam, RagQualityService qualityParam) {
      this(pageClassificationParam, qualityParam, new RagMetrics());
    }
  }

  /** @param documentProcessing extracción de texto y detección de diagramas
   * @param indexing colaboradores de indexación de fragmentos
   * @param idempotentUpload repositorio de idempotencia y su mapper
   * @param limits límites de tamaño de subida y timeout de embeddings
   * @param guardParam guarda de modo de IA por cohorte */
  public RagIngestionService(
      DocumentProcessing documentProcessing,
      Indexing indexing,
      IdempotentUpload idempotentUpload,
      Limits limits,
      CourseAiGuard guardParam) {
    this(documentProcessing, indexing, idempotentUpload, limits, guardParam, null);
  }

  /** @param documentProcessing extracción local y visual
   * @param indexing indexación
   * @param idempotentUpload identidad del pedido
   * @param limits límites vigentes
   * @param guardParam modo del curso
   * @param manager transacciones de las fases de persistencia */
  @org.springframework.beans.factory.annotation.Autowired
  public RagIngestionService(DocumentProcessing documentProcessing, Indexing indexing,
      IdempotentUpload idempotentUpload, Limits limits, CourseAiGuard guardParam, PlatformTransactionManager manager) {
    this.textExtractor = documentProcessing.textExtractor();
    this.diagramDetector = documentProcessing.diagramDetector();
    this.materialIndex = indexing.materialIndex();
    this.documents = indexing.documents();
    this.embeddings = indexing.embeddings();
    this.idempotency = idempotentUpload.idempotency();
    this.mapper = idempotentUpload.mapper();
    this.chunker = indexing.chunker();
    this.pageClassification = indexing.postProcessing().pageClassification();
    this.quality = indexing.postProcessing().quality();
    this.metrics = indexing.postProcessing().metrics();
    this.maxUploadBytes = limits.maxUploadBytes();
    this.uploadValidator = new DocumentUploadValidator(limits.maxUploadBytes());
    this.embeddingTimeout = Duration.ofMillis(limits.embeddingTimeoutMs());
    this.visualIndexer =
        new RagVisualIndexer(
            new RagVisualIndexer.Ports(
                this.diagramDetector,
                this.embeddings,
                documentProcessing.tableExtraction(),
                documentProcessing.ocr(),
                documentProcessing.objectStorage()),
            this.chunker,
            new RagVisualIndexer.Timeouts(
                this.embeddingTimeout, Duration.ofMillis(limits.maxProcessingMs())),
            this.metrics);
    this.guard = guardParam;
    this.execution = new RagUploadExecution(manager, mapper);
  }

  /** @param documentProcessing extracción de texto y detección de diagramas
   * @param indexing colaboradores de indexación de fragmentos
   * @param idempotentUpload repositorio de idempotencia y su mapper
   * @param limits límites de tamaño de subida y timeout de embeddings */
  public RagIngestionService(
      DocumentProcessing documentProcessing,
      Indexing indexing,
      IdempotentUpload idempotentUpload,
      Limits limits) {
    this(documentProcessing, indexing, idempotentUpload, limits, null);
  }

  /** @param courseCohortId cohorte propietaria
   * @param fileName nombre del archivo
   * @param bytes contenido del documento
   * @param idempotencyKey clave de idempotencia
   * @param actor identidad solicitante
   * @return documento indexado */
  public RagDocument upload(
      UUID courseCohortId, String fileName, byte[] bytes, UUID idempotencyKey, CallerIdentity actor)
      throws IOException {
    execution.requireOutside();
    if (courseCohortId == null) {
      throw new IllegalArgumentException("courseCohortId es obligatorio");
    }

    if (guard != null) {
      guard.requireRag(courseCohortId);
    }

    uploadValidator.validateContent(bytes, fileName);

    // Se acota ANTES del hash y de la vectorización: la columna es
    // VARCHAR(255),
    // y persistir un nombre más largo fallaba con 500 después de pagar el
    // proveedor. Mismo criterio que la ingesta asíncrona.
    String materialName = MaterialFileName.truncate(fileName);

    UUID userId = actor != null ? actor.delegatedUserId() : null;
    AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.RAG, courseCohortId, userId);
    AtomicReference<IOException> failure = new AtomicReference<>();
    RagDocument saved =
        AiCallScope.with(
            attribution,
            () -> {
              try {
                return doUpload(courseCohortId, materialName, bytes, idempotencyKey, actor);
              } catch (IOException e) {
                failure.set(e);
                return null;
              }
            });
    if (failure.get() != null) {
      throw failure.get();
    }
    return saved;
  }

  private RagDocument doUpload(
      UUID courseCohortId, String fileName, byte[] bytes, UUID idempotencyKey, CallerIdentity actor)
      throws IOException {
    String hash = hash(courseCohortId, fileName, bytes);
    Optional<JsonNode> replay = execution.local(() -> idempotency.replay(OPERATION, actor, idempotencyKey, hash));
    if (replay.isPresent()) {
      return execution.parse(replay.get());
    }
    // La reserva ya confirmó. Un rechazo definitivo (archivo inválido, calidad
    // insuficiente, curso sin IA) la libera: si no, la clave respondería "en
    // curso" para siempre en vez del 422. Una falla incierta, posterior a un
    // pago al proveedor, conserva la reserva para no pagar dos veces.
    try {
      return indexNew(courseCohortId, fileName, bytes, idempotencyKey, actor);
    } catch (RuntimeException failure) {
      if (definitiveRejection(failure)) {
        execution.releaseQuietly(() -> idempotency.release(OPERATION, actor, idempotencyKey), failure);
      }
      throw failure;
    }
  }

  private static boolean definitiveRejection(RuntimeException failure) {
    return failure instanceof IngestionQualityBelowThresholdException
        || failure instanceof InvalidDocumentSourceException
        || failure instanceof CourseAiDisabledException
        || failure instanceof CodedException coded
            && CatalogCodes.LLM_RAG_INVALID_SOURCE_FILE.equals(coded.code());
  }

  private RagDocument indexNew(
      UUID courseCohortId, String fileName, byte[] bytes, UUID idempotencyKey, CallerIdentity actor)
      throws IOException {
    UUID documentId = UUID.randomUUID();
    long start = System.nanoTime();
    ExtractedDocument extracted;
    try {
      extracted = textExtractor.extractTextWithPages(bytes);
    } catch (IOException exception) {
      metrics.recordIngestionDuration(Duration.ofNanos(System.nanoTime() - start), METRIC_SOURCE_FILE, "failure");
      metrics.recordIngestionFailure(METRIC_SOURCE_FILE, RagFailureReason.CORRUPTED_DOCUMENT);
      // Una IOException del extractor se rechaza con 422 y no deja ninguna
      // fuente creada (CA3 de LLM-EP09-H01); sin este mapeo escapaba como
      // 500. La InvalidDocumentSourceException (cifrado, tipo no permitido) se
      // propaga tal cual para que ApiExceptionHandler no pierda su motivo.
      throw new CodedException(
          CatalogCodes.LLM_RAG_INVALID_SOURCE_FILE,
          "El archivo no es un documento válido o está dañado",
          exception);
    }
    TextChunker.ChunkingResult chunking =
        chunker.createChunksDetailed(courseCohortId, documentId, fileName, extracted.pages());
    metrics.recordTablesWithoutProse(chunking.discardedTableWithoutProse());
    List<DocumentChunk> chunks = new ArrayList<>(chunking.chunks());

    Set<Integer> diagramPages =
        visualIndexer.appendDiagramChunks(courseCohortId, documentId, fileName, bytes, chunks);

    List<ExtractedPage> classifiedPages = visualIndexer.withDiagramSignal(extracted.pages(), diagramPages);

    visualIndexer.appendTableChunks(courseCohortId, documentId, fileName, bytes, chunks);
    List<ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage> classified =
        pageClassification.classify(classifiedPages);
    boolean ocrTruncated =
        visualIndexer.appendOcrChunks(
            new RagVisualIndexer.Source(courseCohortId, documentId, fileName),
            bytes,
            classified,
            chunks);

    String preview =
        extracted.fullText().length() > PREVIEW_LENGTH
            ? extracted.fullText().substring(0, PREVIEW_LENGTH) + "..."
            : extracted.fullText();

    RagDocument document =
        new RagDocument(
            new RagDocument.Identity(documentId, courseCohortId, OffsetDateTime.now()),
            new RagDocument.Metadata(
                fileName,
                bytes.length,
                extracted.totalPages(),
                chunks.size(),
                preview,
                "FILE",
                1,
                null),
            new RagDocument.Lifecycle(true));

    // La calidad se evalúa sobre el texto realmente indexado (texto + OCR,
    // tablas y diagramas) y antes de pagar los embeddings: un material que no
    // pasa el umbral se rechaza sin vectorizar.
    List<ExtractedPage> indexed =
        IngestionQualityEvaluator.withIndexedText(extracted.pages(), chunks);
    var report = quality.assess(document.id(), courseCohortId, null, 1, indexed, ocrTruncated);

    List<String> chunkTexts = chunks.stream().map(DocumentChunk::contentText).toList();
    // En modo léxico no se invoca al proveedor de embeddings (LLM-EP09-H10,
    // CA2):
    // la fila igual se escribe y materializa el tsvector.
    List<EmbeddingResult> chunkEmbeddings =
        RagEmbeddingPolicy.whenEnabled(
            materialIndex.vectorsEnabled(), () -> embedInLots(chunkTexts, documentId, actor));
    Set<UUID> suspects = instructionSuspects(chunks);
    RagDocument saved;
    try {
      saved = execution.local(() -> {
        RagDocument committed = documents.save(document, bytes);
        pageClassification.persist(committed.id(), classified);
        quality.save(report);
        if (suspects.isEmpty()) {
          materialIndex.indexChunks(documentId, chunks, chunkEmbeddings);
        } else {
          LOG.warn(
              "Material con patrones de instrucción [documentId={}, courseCohortId={},"
                  + " fragmentosMarcados={}, traceparent={}, requestId={}]",
              documentId,
              courseCohortId,
              suspects.size(),
              actor.traceparent(),
              actor.requestId());
          materialIndex.indexChunks(documentId, chunks, chunkEmbeddings, suspects);
        }
        idempotency.complete(OPERATION, actor, idempotencyKey, committed.id(), mapper.valueToTree(committed));
        return committed;
      });
    } catch (RuntimeException failure) {
      metrics.recordIngestionDuration(Duration.ofNanos(System.nanoTime() - start), METRIC_SOURCE_FILE, "failure");
      metrics.recordIngestionFailure(METRIC_SOURCE_FILE, RagFailureReason.STORAGE_ERROR);
      throw failure;
    }
    metrics.recordPagesExtracted(extracted.totalPages(), METRIC_SOURCE_FILE, "text");
    metrics.recordChunksCreated(chunks.size(), METRIC_SOURCE_FILE);
    metrics.recordIngestionDuration(Duration.ofNanos(System.nanoTime() - start), METRIC_SOURCE_FILE, "success");
    return saved;
  }

  /** Vectoriza por lotes; si uno falla pese a la resiliencia del Gateway, sus
   * fragmentos quedan sin vector y la ingesta sigue (#3947).
   * @param texts textos de los fragmentos, en orden
   * @param documentId documento que se está indexando
   * @param actor identidad de quien sube, para correlacionar el log
   * @return un resultado por texto; {@code null} si quedó pendiente */
  private List<EmbeddingResult> embedInLots(
      List<String> texts, UUID documentId, CallerIdentity actor) {
    List<EmbeddingResult> results = new ArrayList<>(texts.size());
    int pending = 0;
    for (int from = 0; from < texts.size(); from += EMBEDDING_LOT_SIZE) {
      List<String> lot = texts.subList(from, Math.min(from + EMBEDDING_LOT_SIZE, texts.size()));
      try {
        List<EmbeddingResult> embedded = embeddings.embedBatch(lot, embeddingTimeout);
        for (int i = 0; i < lot.size(); i++) {
          results.add(i < embedded.size() ? embedded.get(i) : null);
        }
      } catch (RuntimeException failure) {
        pending += lot.size();
        LOG.warn(
            "Lote de embeddings fallido, fragmentos pendientes [documentId={}, desde={}, hasta={},"
                + " motivo={}, traceparent={}, requestId={}]",
            documentId,
            from,
            from + lot.size(),
            failure.getClass().getSimpleName(),
            actor.traceparent(),
            actor.requestId());
        results.addAll(java.util.Collections.nCopies(lot.size(), null));
      }
    }
    if (pending > 0) {
      LOG.warn(
          "Ingesta parcial [documentId={}, fragmentosPendientes={}, total={}]",
          documentId, pending, texts.size());
    }
    return results;
  }

  /** Fragmentos con patrones de instrucción según {@link InputGuard} (sin
   * duplicar sus reglas): solo se marcan; excluirlos del contexto depende de un
   * parámetro del ADMIN (#3960).
   *
   * @param chunks fragmentos recién extraídos de la fuente
   * @return ids de los fragmentos sospechosos */
  private Set<UUID> instructionSuspects(List<DocumentChunk> chunks) {
    return chunks.stream()
        .filter(chunk -> inputGuard.isSuspicious(chunk.contentText()))
        .map(DocumentChunk::id)
        .collect(Collectors.toSet());
  }

  private String hash(UUID courseCohortId, String fileName, byte[] bytes) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(courseCohortId.toString().getBytes(StandardCharsets.UTF_8));
      digest.update((byte) '|');
      digest.update(fileName.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) '|');
      digest.update(bytes);
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** Tamaño declarado por el cliente, para cortar antes de cargar el archivo
   * entero en memoria (#669). El límite real lo vuelve a verificar {@link
   * #upload} sobre los bytes ya leídos.
   * @param sizeInBytes tamaño declarado por el cliente
   * @param fileName nombre del archivo, para el mensaje de error */
  public void validateDeclaredUploadSize(long sizeInBytes, String fileName) {
    uploadValidator.validateDeclaredSize(sizeInBytes, fileName);
  }

  /** @param courseCohortId id del curso/cohorte
   * @return fuentes activas del curso */
  public List<RagDocument> list(UUID courseCohortId) {
    return documents.findAllByCourse(courseCohortId);
  }

  /** @param id id del documento
   * @return el documento, si existe (activo o no) */
  public Optional<RagDocument> get(UUID id) {
    return documents.findById(id);
  }

  /** Obtiene el último reporte de calidad de un documento (HU #4008).
   * @param documentId identificador del documento
   * @return el reporte de calidad, si existe */
  public Optional<QualityReport> getQualityReport(UUID documentId) {
    return quality.latest(documentId);
  }

  /** Lista los fragmentos indexados de un documento de forma paginada.
   * @param id id del documento
   * @param page número de página (base 0)
   * @param size tamaño de página
   * @return página de fragmentos */
  public DocumentChunkPage getChunks(UUID id, int page, int size) {
    return materialIndex.getChunks(id, page, size);
  }

  /** @param id id del documento
   * @return chunks indexados del documento */
  public List<DocumentChunk> getChunks(UUID id) {
    return materialIndex.getChunks(id);
  }

  /** @param id id del documento
   * @return los bytes del PDF original, si el documento tiene contenido */
  public Optional<byte[]> getPdfBytes(UUID id) {
    return documents.findById(id).flatMap(doc -> Optional.ofNullable(documents.getPdfBytes(id)));
  }

  /** @param pdfBytes contenido del PDF a inspeccionar
   * @return imágenes detectadas en el PDF */
  public List<ImageDetection> detectImages(byte[] pdfBytes) {
    return diagramDetector.detectImages(pdfBytes);
  }

  /** @param pdfBytes contenido del PDF
   * @param imageIndex índice de la imagen dentro del PDF
   * @return el diagrama decodificado */
  public DiagramDecodeResult decodeImage(byte[] pdfBytes, int imageIndex) {
    return diagramDetector.decodeDiagram(pdfBytes, imageIndex);
  }

  /** Persiste manualmente un diagrama ya decodificado (ej. revisado por un
   * docente) como chunk semántico nuevo, calculando su embedding — portado de
   * `RagController.indexDiagramChunk` en la demo.
   * @param documentId id del documento al que pertenece el diagrama
   * @param result diagrama ya decodificado a indexar */
  public void indexDiagram(UUID documentId, DiagramDecodeResult result) {
    RagDocument document =
        documents
            .findById(documentId)
            .orElseThrow(() -> new CodedException(
                CatalogCodes.LLM_RAG_DOCUMENT_NOT_FOUND, "Fuente no encontrada: " + documentId,
                Map.of("documentId", documentId.toString())).withHttpStatus(HTTP_UNPROCESSABLE));

    UUID cohortId = document.courseCohortId();
    if (guard != null) {
      guard.requireRag(cohortId);
    }

    String content = visualIndexer.diagramChunkContent(result);
    DocumentChunk chunk =
        DocumentChunk.nuevo(
            cohortId,
            documentId,
            document.fileName(),
            result.pageNumber(),
            document.chunkCount() + 1,
            content);
    materialIndex.addChunk(
        chunk,
        materialIndex.vectorsEnabled()
            ? visualIndexer.embedSafely(cohortId, content)
            : null);
  }

  /** Carga y auto-indexa el PDF de demostración PRD en la base de datos.
   * @param courseCohortId curso/cohorte destino
   * @param idempotencyKey clave de idempotencia de la subida
   * @param actor identidad de quien dispara la carga
   * @return el documento de muestra ya subido e indexado
   * @throws IOException si el archivo de muestra no se puede leer */
  public RagDocument uploadSample(UUID courseCohortId, UUID idempotencyKey, CallerIdentity actor)
      throws IOException {
    try (InputStream is =
        getClass().getResourceAsStream("/" + SAMPLE_PDF_FOLDER + "/" + SAMPLE_PDF_NAME)) {
      if (is != null) {
        byte[] bytes = is.readAllBytes();
        return upload(courseCohortId, SAMPLE_PDF_NAME, bytes, idempotencyKey, actor);
      }
    } catch (IOException ignored) {
    }

    Path[] candidates = {
      Paths.get("src", "main", "resources", SAMPLE_PDF_FOLDER, SAMPLE_PDF_NAME),
      Paths.get("docs", SAMPLE_PDF_FOLDER, SAMPLE_PDF_NAME),
      Paths.get("llm-service", "docs", SAMPLE_PDF_FOLDER, SAMPLE_PDF_NAME),
      Paths.get("..", "docs", SAMPLE_PDF_FOLDER, SAMPLE_PDF_NAME)
    };
    for (Path path : candidates) {
      if (Files.exists(path)) {
        try {
          byte[] bytes = Files.readAllBytes(path);
          return upload(courseCohortId, SAMPLE_PDF_NAME, bytes, idempotencyKey, actor);
        } catch (IOException exception) {
          throw new IllegalStateException(
              "Error al leer el archivo de muestra: " + path, exception);
        }
      }
    }
    throw new IllegalArgumentException(
        "No se encontró el archivo de muestra '" + SAMPLE_PDF_NAME + "'.");
  }
}

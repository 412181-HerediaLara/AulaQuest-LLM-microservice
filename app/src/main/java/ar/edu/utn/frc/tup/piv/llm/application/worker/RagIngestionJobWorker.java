package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialMetricContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptTextNormalizer;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Worker de ingesta asíncrona de material del curso (HU 4477). Reclama
 * trabajos y, según el tipo, descarga y extrae el texto. Un fallo transitorio
 * se reprograma; uno permanente va a DLQ y emite
 * {@code MATERIAL_INDEXING_FAILED}; uno exitoso emite {@code MATERIAL_INDEXED}. */
@Component
public class RagIngestionJobWorker {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagIngestionJobWorker.class);

  /** eventType del fallo permanente, hacia Tema 02. Antes era
   * {@code COURSE_MATERIAL_INGESTION_FAILED} (#7609). */
  static final String MATERIAL_INDEXING_FAILED = "MATERIAL_INDEXING_FAILED";

  /** eventType del resultado exitoso de la ingesta, hacia Tema 02 (#7444). */
  static final String MATERIAL_INDEXED = "MATERIAL_INDEXED";

  /** details del evento cuando el material no es una fuente indexable. */
  static final String INVALID_SOURCE = "INVALID_SOURCE";

  /** details del evento cuando el video no expone subtítulos. */
  static final String TRANSCRIPT_UNAVAILABLE = "TRANSCRIPT_UNAVAILABLE";

  /** details del evento cuando el proveedor de captions bloqueó o limitó la
   * extracción y se agotaron los reintentos (no implica que el video carezca de
   * subtítulos: es un fallo de plataforma republicable). */
  static final String TRANSCRIPT_BLOCKED = "TRANSCRIPT_BLOCKED";

  /** details del evento cuando el origen falló o no respondió. */
  static final String SOURCE_UNREACHABLE = "SOURCE_UNREACHABLE";

  /** details del evento cuando el origen rechazó la petición (4xx). */
  static final String SOURCE_REJECTED = "SOURCE_REJECTED";

  /** details del evento cuando el Gateway falló o no respondió. */
  static final String GATEWAY_UNREACHABLE = "GATEWAY_UNREACHABLE";

  /** details del evento cuando el Gateway rechazó la petición (4xx). */
  static final String GATEWAY_REJECTED = "GATEWAY_REJECTED";

  /** details del evento cuando la extracción de video está deshabilitada. */
  static final String VIDEO_DISABLED = "VIDEO_DISABLED";

  /** details del evento para un fallo no reconocido. */
  static final String PROCESSING_ERROR = "PROCESSING_ERROR";

  /** details del evento cuando un fallo transitorio agotó los reintentos. Se
   * distingue de {@link #PROCESSING_ERROR}: el origen puede ser válido y solo
   * la plataforma no consiguió procesarlo dentro del presupuesto de intentos. */
  static final String RETRIES_EXHAUSTED = "RETRIES_EXHAUSTED";

  /** details del evento cuando el objeto no existe en el almacenamiento,
   * después de agotar los reintentos (#7607). */
  static final String OBJECT_NOT_FOUND = "OBJECT_NOT_FOUND";

  /** details del evento cuando la URL prefirmada venció, su firma es
   * inválida o el destino no se admite (#7607). */
  static final String OBJECT_ACCESS_DENIED = "OBJECT_ACCESS_DENIED";

  /** details del evento cuando el objeto descargado supera el tope. */
  static final String SIZE_LIMIT_EXCEEDED = "SIZE_LIMIT_EXCEEDED";

  /** details del evento cuando el material no supera el umbral de calidad. */
  static final String QUALITY_BELOW_THRESHOLD = "QUALITY_BELOW_THRESHOLD";

  /** Código del contrato para un HTML sin texto indexable. */
  static final String QUALITY_CHECK_FAILED = "QUALITY_CHECK_FAILED";

  /** Jobs reclamados por esta instancia que todavía están en ejecución. El
   * heartbeat solo renueva estos: los de otra instancia no se tocan. */
  private final Map<UUID, RagIngestionJob> runningJobs = new ConcurrentHashMap<>();

  /** Intentos máximos antes de descartar un trabajo huérfano. */
  private final int maxAttempts;

  /** Antigüedad a partir de la cual un {@code RUNNING} es huérfano. */
  private final Duration staleJobAfter;

  /** Cola interna de trabajos de ingesta. */
  private final RagIngestionWorkerQueuePort jobs;

  /** Indexa el texto extraído reutilizando el pipeline RAG. */
  private final RagMaterialIndexer ingestion;

  /** Extrae el texto principal de una URL externa (LINK). */
  private final UrlExtractionPort urlExtraction;

  /** Descarga binarios y transcripciones de Cursos por el Gateway (VIDEO). */
  private final CourseContentPort courseContent;

  /** Material por referencia: copia del staging o URL prefirmada (T17). */
  private final MaterialFetcher materials;

  /** Extrae la transcripción de subtítulos de un video (VIDEO). */
  private final VideoTranscriptPort videoTranscript;

  /** Extrae texto y páginas de un documento ofimático (FILE). */
  private final DocumentExtractionPort documentExtraction;

  /** Extrae secciones de Markdown editable (FILE con `text/markdown`). */
  private final MarkdownExtractionPort markdownExtraction;

  /** Extrae secciones de un archivo HTML (FILE con `text/html`). */
  private final HtmlDocumentExtractionPort htmlExtraction;

  /** Resuelve, valida y extrae repositorios de GitHub (REPOSITORY). */
  private final RepositoryMaterialExtractor repositoryExtractor;

  /** Detecta y decodifica diagramas del PDF (FILE, #3989). */
  private final DiagramSignalEnricher diagramEnricher;

  /** OCR de una imagen publicada como material (FILE, contrato v1.4.0). */
  private final ImageTextExtractor imageText;

  /** Valida tamaño y firma de un documento descargado (FILE). */
  private final DocumentUploadValidator uploadValidator;

  /** Clasifica los fallos del trabajo y resuelve su código estable. */
  private final RagJobFailureClassifier failureClassifier = new RagJobFailureClassifier();

  /** Cierra el trabajo y publica su resultado a Tema 02 en una transacción. */
  private final RagIngestionFailureReporter failures;

  /** Métricas de observabilidad RAG (gauge de trabajos en ejecución, #4009). */
  private final RagMetrics metrics;

  /** Espera antes de cada reintento, indexada por número de reintento. */
  private final List<Duration> backoff;

  /** Reloj inyectable: hace testeable el cálculo del próximo intento. */
  private final Clock clock;

  /** Interruptor de la extracción de subtítulos. */
  private final boolean videoEnabled;
  /** Guarda de acceso a modelos por cohorte. */
  private final CourseAiGuard guard;

  /** Constructor principal con guarda de acceso a modelos y umbrales de lease.
   * @param dependencies colaboradores de extracción e indexado
   * @param options opciones de ejecución del worker
   * @param guardParam guarda de acceso a modelos por cohorte
   * @param staleJobAfterParam umbral de huérfano
   * @param maxAttemptsParam intentos máximos */
  @Autowired
  public RagIngestionJobWorker(
      Dependencies dependencies,
      Options options,
      CourseAiGuard guardParam,
      @Value("${llm.rag.worker-stale-after:PT15M}") Duration staleJobAfterParam,
      @Value("${llm.rag.worker-max-attempts:4}") int maxAttemptsParam) {
    this.jobs = dependencies.jobs();
    this.ingestion = dependencies.ingestion();
    this.urlExtraction = dependencies.extractors().urlExtraction();
    this.courseContent = dependencies.extractors().downloads().courseContent();
    this.materials =
        new MaterialFetcher(
            dependencies.extractors().downloads().objectDownload(),
            dependencies.extractors().downloads().staging());
    this.videoTranscript = dependencies.extractors().videoTranscript();
    this.documentExtraction = dependencies.extractors().documents().extraction();
    this.markdownExtraction = dependencies.extractors().documents().markdown();
    this.htmlExtraction = dependencies.extractors().documents().html();
    Extractors.Repository repository = dependencies.extractors().repository();
    this.repositoryExtractor = repository == null
        ? new RepositoryMaterialExtractor(null, RepositoryLimits.DEFAULTS)
        : new RepositoryMaterialExtractor(repository.extraction(), repository.limits());
    this.diagramEnricher =
        new DiagramSignalEnricher(dependencies.extractors().documents().diagramDetector());
    this.imageText =
        new ImageTextExtractor(
            dependencies.extractors().documents().ocr(), options.imageOcrBudget());
    this.uploadValidator = new DocumentUploadValidator(options.maxUploadBytes());
    this.failures = dependencies.failures();
    this.metrics = dependencies.metrics();
    this.videoEnabled = options.videoEnabled();
    this.clock = options.clock();
    this.maxAttempts = maxAttemptsParam;
    this.staleJobAfter = staleJobAfterParam;
    // backoffFor() indexa esta lista: una configuracion vacia revienta en el
    // primer reintento, en medio de la ingesta y no al arrancar. Falla aqui.
    if (options.backoff().isEmpty()) {
      throw new IllegalArgumentException("llm.rag.ingestion-backoff-ms no puede estar vacio");
    }
    this.backoff = options.backoff();
    this.guard = guardParam;
  }

  /** Sin guarda, con umbrales de lease explícitos (tests).
   * @param dependencies colaboradores de extracción e indexado
   * @param options opciones de ejecución del worker
   * @param staleJobAfterParam umbral de huérfano
   * @param maxAttemptsParam intentos máximos */
  public RagIngestionJobWorker(
      Dependencies dependencies,
      Options options,
      Duration staleJobAfterParam,
      int maxAttemptsParam) {
    this(dependencies, options, null, staleJobAfterParam, maxAttemptsParam);
  }

  /** @param urlExtraction extractor de enlaces (LINK)
   * @param downloads descargas de Cursos y del almacenamiento (FILE/VIDEO)
   * @param videoTranscript subtítulos del proveedor (VIDEO)
   * @param documents extractores de archivos (FILE)
   * @param repository extractor de repositorios (REPOSITORY) */
  public record Extractors(
      UrlExtractionPort urlExtraction,
      Downloads downloads,
      VideoTranscriptPort videoTranscript,
      Documents documents,
      Repository repository) {

    /** @param extraction resolución y descarga del repositorio
     * @param limits límites aplicados a la extracción */
    public record Repository(RepositoryExtractionPort extraction, RepositoryLimits limits) { }

    /** Compatibilidad con los orígenes FILE/LINK/VIDEO, sin repositorios.
     * @param urlExtractionParam extractor de enlaces
     * @param downloadsParam descargas de material
     * @param videoTranscriptParam subtítulos de video
     * @param documentsParam extractores de archivos */
    public Extractors(
        UrlExtractionPort urlExtractionParam,
        Downloads downloadsParam,
        VideoTranscriptPort videoTranscriptParam,
        Documents documentsParam) {
      this(urlExtractionParam, downloadsParam, videoTranscriptParam, documentsParam, (Repository) null);
    }

    /** Compatibilidad con repositorios y límites por defecto.
     * @param urlExtractionParam extractor de enlaces
     * @param downloadsParam descargas de material
     * @param videoTranscriptParam subtítulos de video
     * @param documentsParam extractores de archivos
     * @param repositoryParam extractor de repositorios */
    public Extractors(
        UrlExtractionPort urlExtractionParam,
        Downloads downloadsParam,
        VideoTranscriptPort videoTranscriptParam,
        Documents documentsParam,
        RepositoryExtractionPort repositoryParam) {
      this(urlExtractionParam, downloadsParam, videoTranscriptParam, documentsParam,
          new Repository(repositoryParam, RepositoryLimits.DEFAULTS));
    }


    /** Extractores de archivos.
     * @param extraction texto y páginas de documentos y texto plano
     * @param diagramDetector detección de diagramas del PDF
     * @param ocr OCR de imágenes publicadas como material
     * @param markdown extracción de secciones Markdown
     * @param html extracción de secciones de un archivo HTML */
    public record Documents(
        DocumentExtractionPort extraction,
        DiagramDetectionPort diagramDetector,
        OcrPort ocr,
        MarkdownExtractionPort markdown,
        HtmlDocumentExtractionPort html) {

      /** Compatibilidad sin HTML.
       * @param extractionParam texto y páginas de documentos
       * @param diagramDetectorParam detección de diagramas
       * @param ocrParam OCR de imágenes
       * @param markdownParam extracción de secciones Markdown */
      public Documents(
          DocumentExtractionPort extractionParam,
          DiagramDetectionPort diagramDetectorParam,
          OcrPort ocrParam,
          MarkdownExtractionPort markdownParam) {
        this(extractionParam, diagramDetectorParam, ocrParam, markdownParam, null);
      }

      /** Compatibilidad sin Markdown ni HTML.
       * @param extractionParam texto y páginas de documentos
       * @param diagramDetectorParam detección de diagramas
       * @param ocrParam OCR de imágenes */
      public Documents(
          DocumentExtractionPort extractionParam,
          DiagramDetectionPort diagramDetectorParam,
          OcrPort ocrParam) {
        this(extractionParam, diagramDetectorParam, ocrParam, null, null);
      }
    }

    /** Descargas de material.
     * @param courseContent descarga de transcripciones de Cursos (VIDEO)
     * @param objectDownload descarga el material por URL prefirmada (FILE, T17)
     * @param staging copia del material bajada al recibir el evento (FILE) */
    public record Downloads(
        CourseContentPort courseContent,
        ObjectDownloadPort objectDownload,
        MaterialStagingPort staging) { }
  }

  /** Colaboradores de extracción, indexado y reporte de fallos del worker.
   * @param jobs cola interna de trabajos
   * @param ingestion servicio de indexado
   * @param extractors extractores por tipo de material
   * @param failures descarte transaccional con su evento de aviso
   * @param metrics métricas de observabilidad RAG */
  public record Dependencies(
      RagIngestionWorkerQueuePort jobs,
      RagMaterialIndexer ingestion,
      Extractors extractors,
      RagIngestionFailureReporter failures,
      RagMetrics metrics) { }

  /** Opciones de ejecución del worker.
   * @param videoEnabled extracción de video habilitada
   * @param maxUploadBytes tope de bytes del documento
   * @param clock reloj inyectable
   * @param backoff espera antes de cada reintento
   * @param imageOcrBudget presupuesto máximo del OCR de una imagen */
  public record Options(
      boolean videoEnabled,
      long maxUploadBytes,
      Clock clock,
      List<Duration> backoff,
      Duration imageOcrBudget) { }

  /** Procesa todos los trabajos listos, uno por uno, hasta vaciar la cola. */
  @Scheduled(
      initialDelayString = "${llm.rag.worker-initial-delay-ms:0}",
      fixedDelayString = "${llm.rag.worker-delay-ms:5000}")
  public void processNext() {
    recoverOrphanedJobs();
    Optional<RagIngestionJob> next = jobs.claimNextQueued();
    while (next.isPresent()) {
      process(next.get());
      next = jobs.claimNextQueued();
    }
  }

  /** Renueva el lease de los jobs que esta instancia está procesando. Lo invoca
   * {@link RagHeartbeatScheduler} en un hilo propio, para no compartir el
   * scheduler global ni el hilo de {@link #processNext()}. */
  public void heartbeatRunningJobs() {
    jobs.touchClaims(List.copyOf(runningJobs.values()));
  }

  /** Devuelve a la cola los trabajos que quedaron {@code RUNNING} sin cerrar, y
   * manda a DLQ los que además agotaron sus intentos, notificándolos a Tema 02.
   * Se corre en cada tick para que la recuperación no dependa de un reinicio. */
  private void recoverOrphanedJobs() {
    // PROCESSING_ERROR y no RETRIES_EXHAUSTED: el material puede ser válido,
    // lo que se agotó fueron los intentos de una plataforma que perdió al
    // worker. Avisar "reintentos agotados" induciría a Tema 02 a pedir al
    // docente que re-suba un archivo que en realidad está bien.
    // backoffFor(1): un huérfano ya esperó staleJobAfter, así que el primer
    // peldaño del backoff basta para sacarlo del ciclo del tick.
    List<RagIngestionJob> discarded =
        failures.recoverAndReport(
            OffsetDateTime.now(clock).minus(staleJobAfter), maxAttempts,
            backoffFor(1), PROCESSING_ERROR);
    if (!discarded.isEmpty()) {
      LOG.warn(
          "Ingesta RAG: {} trabajos RUNNING huérfanos descartados a DLQ",
          discarded.size());
    }
  }

  /** @param job trabajo reclamado */
  private void process(RagIngestionJob job) {
    Map<String, String> previousContext = MDC.getCopyOfContextMap();
    metrics.markJobRunning();
    long start = System.nanoTime();
    LOG.info(
        "Ingesta RAG [jobId={}, materialId={}, version={}, type={}, requestId={}, traceparent={}]",
        job.id(),
        job.contentId(),
        job.version(),
        job.sourceType(),
        job.requestId(),
        job.traceparent());
    // La correlación del job entra al MDC: el evento de fallo sale por el outbox
    // hereda su X-Request-Id y traceparent, y la cohorte particiona los logs.
    if (job.requestId() != null) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, job.requestId());
    }
    if (job.traceparent() != null) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, job.traceparent());
    }
    MDC.put(TraceContext.COURSE_COHORT_ID_MDC_KEY, job.courseCohortId().toString());
    runningJobs.put(job.id(), job);
    boolean requeued = false;
    try {
      if (guard != null && !guard.allowsRag(job.courseCohortId())) {
        LOG.info(
            "Ingesta RAG: cohorte sin IA, se difiere el trabajo [jobId={}, cohorte={}]",
            job.id(),
            job.courseCohortId());
        // La copia del staging se conserva: la URL prefirmada vence a los 30 min
        // y la reanudación la necesita (el staging la purga a las 24 h).
        requeued = failures.deferAndReport(job);
        return;
      }
      if (job.sourceType() == SourceType.VIDEO && !videoEnabled) {
        discardPermanently(
            job, job.attempts() + 1, "La extracción de video está deshabilitada", VIDEO_DISABLED);
        return;
      }
      RagMaterialIndexer.Indexed indexed =
          AiCallScope.with(
              new AiCallAttribution(AiCallDomain.RAG, job.courseCohortId(), null),
              () -> {
                Extraction extracted = extract(job);
                return ingestion.ingestText(job, extracted.pages(), extracted.bytes());
              });
      RagDocument document = indexed.document();
      if (!failures.completeAndReport(job, document, indexed.reportedVersion())) {
        // Retirado mientras se indexaba: el listener ya cerró el trabajo.
        LOG.info("Ingesta terminada sobre un trabajo ya cerrado, sin resultado [jobId={}]",
            job.id());
        return;
      }
      RagMaterialMetricContext metricContext = RagMaterialMetricContext.from(job).orElse(null);
      metrics.recordJobStateTransition(metricContext, RagJobState.SUCCEEDED);
      metrics.recordPagesExtracted(
          metricContext, document.pageCount(), job.sourceType().name(), "text");
      metrics.recordChunksCreated(metricContext, document.chunkCount(), job.sourceType().name());
      metrics.recordIngestionDuration(
          metricContext, Duration.ofNanos(System.nanoTime() - start), job.sourceType().name(), "success");
      if (!document.active()) {
        // Shadow Indexing: la versión nueva quedó pendiente de activación manual.
        metrics.recordUnactivatedIndexAlert();
      }
    } catch (RuntimeException failure) {
      metrics.recordIngestionDuration(
          RagMaterialMetricContext.from(job).orElse(null),
          Duration.ofNanos(System.nanoTime() - start), job.sourceType().name(), "failure");
      requeued = handleFailure(job, failure);
    } finally {
      runningJobs.remove(job.id(), job);
      if (!requeued) {
        // Cerrado (indexado, fallido o descartado): la copia ya no se usa.
        failures.releaseOwned(job, () -> materials.release(job));
      }
      TraceContext.restoreMdc(previousContext);
      metrics.markJobFinished();
    }
  }

  /** Resultado de extraer un material.
   * @param pages páginas extraídas, en orden
   * @param bytes contenido crudo del PDF, o {@code null} para LINK/VIDEO */
  private record Extraction(List<ExtractedPage> pages, byte[] bytes) { }

  /** @param job trabajo a extraer
   * @return las páginas extraídas y el binario, si lo hubo */
  private Extraction extract(RagIngestionJob job) {
    return switch (job.sourceType()) {
      case FILE -> extractFile(job);
      case LINK ->
          new Extraction(
              List.of(new ExtractedPage(1, urlExtraction.extractMainText(job.url()))), null);
      case VIDEO -> new Extraction(List.of(new ExtractedPage(1, extractVideo(job))), null);
      case REPOSITORY -> extractRepository(job);
    };
  }

  /** Punto de extensión del origen REPOSITORY; se implementa en las unidades
   * U03/U04 del SDD 07.
   * @param job trabajo de repositorio
   * @return las páginas extraídas del repositorio */
  private Extraction extractRepository(RagIngestionJob job) {
    return new Extraction(repositoryExtractor.extract(job), null);
  }

  /** Descarga por URL prefirmada, valida tipo, tamaño, SHA-256 (#7606) y
   * firma, y extrae. Los jobs sin {@code mediaType}, previos al contrato,
   * siguen por el Gateway para no morir al desplegar (T17).
   * @param job trabajo FILE
   * @return las páginas extraídas y el binario descargado */
  private Extraction extractFile(RagIngestionJob job) {
    if (job.source().mediaType() == null) {
      return extractLegacyFile(job);
    }
    String mediaType = job.source().mediaType();
    // Rechazo temprano por metadatos declarados, antes de descargar (T19).
    uploadValidator.validateMediaType(mediaType);
    uploadValidator.validateDeclaredMaterialSize(job.source().sizeBytes());
    if (SupportedMediaTypes.isImage(mediaType)) {
      imageText.ensureAvailable();
    }
    DownloadedObject downloaded = materials.fetch(job);
    // Antes de extraer: con la huella distinta no se indexa nada.
    uploadValidator.validateContentHash(job.source().contentHash(), downloaded.sha256());
    uploadValidator.validateDocumentSignature(downloaded.bytes(), mediaType);
    if (SupportedMediaTypes.isMarkdown(mediaType)) {
      return new Extraction(
          markdownExtraction.extract(
              new String(downloaded.bytes(), java.nio.charset.StandardCharsets.UTF_8), null, null),
          downloaded.bytes());
    }
    if (SupportedMediaTypes.isHtml(mediaType)) {
      if (htmlExtraction == null) {
        throw new MaterialRejectionException(
            MaterialIndexingFailureReason.INVALID_FILE.name(),
            "No hay extractor HTML configurado");
      }
      List<ExtractedPage> pages = htmlExtraction.extract(downloaded.bytes());
      if (pages.isEmpty()) {
        throw new MaterialRejectionException(
            QUALITY_CHECK_FAILED, "El HTML no tiene texto indexable");
      }
      return new Extraction(pages, downloaded.bytes());
    }
    if (SupportedMediaTypes.isImage(mediaType)) {
      return new Extraction(imageText.extract(job, downloaded.bytes()), downloaded.bytes());
    }
    return extractDocument(downloaded.bytes(), mediaType);
  }

  /** Extrae un documento o texto del contrato. Las señales de diagramas se
   * calculan solo sobre un PDF: PDFBox no abre un ofimático ni un CSV.
   * @param bytes contenido descargado y ya validado
   * @param mediaType tipo declarado
   * @return las páginas extraídas y el binario */
  private Extraction extractDocument(byte[] bytes, String mediaType) {
    if (SupportedMediaTypes.isPdf(mediaType)) {
      return extractPdf(bytes);
    }
    uploadValidator.validateDetectedOfficeType(
        mediaType, documentExtraction.detectMediaType(bytes));
    try {
      return new Extraction(documentExtraction.extractTextWithPages(bytes).pages(), bytes);
    } catch (IOException readFailure) {
      throw new UncheckedIOException(readFailure);
    }
  }

  /** Job FILE previo al contrato: ruta relativa del Gateway y validación
   * multi-formato como antes del deploy.
   * @param job trabajo FILE legacy
   * @return las páginas extraídas y el binario descargado */
  private Extraction extractLegacyFile(RagIngestionJob job) {
    byte[] bytes = courseContent.downloadDocument(job.url(), job.traceparent(), job.requestId());
    uploadValidator.validateContent(bytes, job.contentId());
    return extractPdf(bytes);
  }

  private Extraction extractPdf(byte[] bytes) {
    try {
      List<ExtractedPage> pages = documentExtraction.extractTextWithPages(bytes).pages();
      return new Extraction(diagramEnricher.enrich(pages, bytes), bytes);
    } catch (IOException readFailure) {
      throw new UncheckedIOException(readFailure);
    }
  }

  /** Obtiene la transcripción del video: la de Cursos si está disponible, o la
   * de los subtítulos del proveedor (YouTube) en su defecto.
   * @param job trabajo VIDEO
   * @return el texto de la transcripción */
  private String extractVideo(RagIngestionJob job) {
    if (job.transcriptUrl() != null && !job.transcriptUrl().isBlank()) {
      return TranscriptTextNormalizer.normalize(
          courseContent.downloadTranscript(job.transcriptUrl(), job.traceparent(), job.requestId()));
    }
    return videoTranscript.extractTranscript(job.url(), job.source().language());
  }

  /** @param job trabajo fallido
   * @param failure fallo capturado
   * @return {@code true} si el trabajo volvió a la cola para reintentarse */
  private boolean handleFailure(RagIngestionJob job, RuntimeException failure) {
    if (failure instanceof RagMaterialIndexer.MaterialRemovedException) {
      // El listener ya dejó el trabajo en DEAD_LETTER al procesar la baja. No se
      // reintenta ni se emite evento: un INDEXING_FAILED por un material
      // deliberadamente retirado sería ruido para Tema 02.
      LOG.info("Ingesta abortada, el material fue dado de baja [jobId={}]", job.id());
      return false;
    }
    int attempts = job.attempts() + 1;
    String errorCode = failureClassifier.lastErrorCode(failure);
    if (failureClassifier.isCourseAiDisabled(failure)) {
      // La cohorte dejó de poder vectorizar en medio del indexado: es un cambio
      // de configuración, no un fallo del material. Se difiere igual que un
      // material recibido sin IA y se reanuda si la cohorte vuelve a tenerla;
      // pasadas 24 h expira con STAGING_EXPIRED. Descartarlo sería perder
      // material válido por un cambio de modo.
      LOG.info(
          "Ingesta RAG: la cohorte perdió la IA durante el indexado, se difiere [jobId={}]",
          job.id());
      return failures.deferAndReport(job);
    }
    if (RagJobFailureClassifier.isTranscriptBlocked(failure)) {
      metrics.recordVideoTranscriptBlocked();
    }
    if (RagJobFailureClassifier.isQualityFailure(failure)) {
      // Material bajo el umbral de calidad (#3989/3995): queda FAILED. Si es
      // por referencia es terminal y el reporter publica QUALITY_CHECK_FAILED
      // (#7610); si es anterior al contrato se reintenta por la API.
      LOG.warn("Ingesta RAG: material bajo umbral de calidad, queda FAILED [jobId={}]", job.id());
      failures.reportFailed(job, attempts, errorCode, QUALITY_BELOW_THRESHOLD);
      return false;
    }
    if (failureClassifier.isPermanentEmbeddingFailure(failure)) {
      // Configuración inválida del modelo o vector de dimensión incorrecta:
      // reintentar no lo corrige. Queda FAILED y se reintenta por API una vez
      // corregida la configuración.
      LOG.warn(
          "Ingesta RAG: fallo permanente de embeddings, queda FAILED [jobId={}, code={}]",
          job.id(),
          errorCode);
      failures.reportFailed(job, attempts, errorCode, PROCESSING_ERROR);
      return false;
    }
    boolean transientFailure = failureClassifier.isTransient(failure);
    if (transientFailure && attempts < maxAttempts) {
      Duration wait = backoffFor(attempts);
      if (!failures.requeueOwned(job, attempts, OffsetDateTime.now(clock).plus(wait), errorCode)) {
        // Otra instancia ya tomó el trabajo: no se reencoló nada en su nombre.
        LOG.info("Ingesta transitoria sobre un claim ya reemplazado [jobId={}, code={}]", job.id(), errorCode);
        return false;
      }
      LOG.warn(
          "Ingesta transitoria, se reintenta en {} [jobId={}, attempts={}, code={}]",
          wait,
          job.id(),
          attempts,
          errorCode);
      metrics.recordJobStateTransition(
          RagMaterialMetricContext.from(job).orElse(null), RagJobState.QUEUED);
      return true;
    }
    discardPermanently(
        job,
        attempts,
        errorCode,
        transientFailure
            ? RagJobFailureClassifier.exhaustedDetails(failure)
            : RagJobFailureClassifier.stableDetails(failure));
    return false;
  }

  /** @param attempts intentos ya consumidos, incluyendo este
   * @return espera antes del siguiente intento. El último valor configurado se
   *     repite si la lista es más corta que el número de reintentos. */
  private Duration backoffFor(int attempts) {
    return backoff.get(Math.min(attempts, backoff.size()) - 1);
  }

  /** Manda el trabajo a DLQ y emite el evento de fallo hacia Tema 02.
   * @param job trabajo a descartar
   * @param attempts intentos ya consumidos, incluido este
   * @param reason causa legible, conservada solo en {@code last_error}
   * @param details código estable para el evento, sin URL ni excepción */
  private void discardPermanently(
      RagIngestionJob job, int attempts, String reason, String details) {
    LOG.warn("Ingesta a Dead-Letter [jobId={}, reason={}]", job.id(), reason);
    failures.discardAndReport(job, attempts, reason, details);
  }
}

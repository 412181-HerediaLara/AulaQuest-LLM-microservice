package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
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
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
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

  /** Intentos máximos antes de descartar un trabajo transitorio en DLQ: un
   * primer intento más tres reintentos (US #4446). */
  private static final int MAX_ATTEMPTS = 4;

  /** Antigüedad a partir de la cual un {@code RUNNING} se considera huérfano.
   * Un trabajo real tarda un par de minutos (Tika sobre 25 MB más el embedding),
   * así que el umbral es holgado para no robarle el job a un worker lento. */
  private static final Duration STALE_JOB_AFTER = Duration.ofMinutes(15);

  /** Cola interna de trabajos de ingesta. */
  private final RagIngestionJobRepository jobs;

  /** Indexa el texto extraído reutilizando el pipeline RAG. */
  private final RagMaterialIndexer ingestion;

  /** Extrae el texto principal de una URL externa (LINK). */
  private final UrlExtractionPort urlExtraction;

  /** Descarga binarios y transcripciones de Cursos por el Gateway (VIDEO). */
  private final CourseContentPort courseContent;

  /** Descarga el PDF por la URL prefirmada del almacenamiento (FILE, T17). */
  private final ObjectDownloadPort objectDownload;

  /** Extrae la transcripción de subtítulos de un video (VIDEO). */
  private final VideoTranscriptPort videoTranscript;

  /** Extrae texto y páginas de un documento ofimático (FILE). */
  private final DocumentExtractionPort documentExtraction;

  /** Detecta y decodifica diagramas del PDF (FILE, #3989). */
  private final DiagramSignalEnricher diagramEnricher;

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

  /** @param dependencies colaboradores de extracción e indexado
   * @param options opciones de ejecución del worker */
  public RagIngestionJobWorker(Dependencies dependencies, Options options) {
    this.jobs = dependencies.jobs();
    this.ingestion = dependencies.ingestion();
    this.urlExtraction = dependencies.extractors().urlExtraction();
    this.courseContent = dependencies.extractors().downloads().courseContent();
    this.objectDownload = dependencies.extractors().downloads().objectDownload();
    this.videoTranscript = dependencies.extractors().videoTranscript();
    this.documentExtraction = dependencies.extractors().documentExtraction();
    this.diagramEnricher =
        new DiagramSignalEnricher(dependencies.extractors().diagramDetector());
    this.uploadValidator = new DocumentUploadValidator(options.maxUploadBytes());
    this.failures = dependencies.failures();
    this.metrics = dependencies.metrics();
    this.videoEnabled = options.videoEnabled();
    this.clock = options.clock();
    // backoffFor() indexa esta lista: una configuracion vacia revienta en el
    // primer reintento, en medio de la ingesta y no al arrancar. Falla aqui.
    if (options.backoff().isEmpty()) {
      throw new IllegalArgumentException("llm.rag.ingestion-backoff-ms no puede estar vacio");
    }
    this.backoff = options.backoff();
  }

  /** Extractores por tipo de material.
   * @param urlExtraction extractor de enlaces (LINK)
   * @param downloads descargas de Cursos y del almacenamiento (FILE/VIDEO)
   * @param videoTranscript subtítulos del proveedor (VIDEO)
   * @param documentExtraction extracción de documentos (FILE)
   * @param diagramDetector detección de diagramas del PDF (FILE) */
  public record Extractors(
      UrlExtractionPort urlExtraction,
      Downloads downloads,
      VideoTranscriptPort videoTranscript,
      DocumentExtractionPort documentExtraction,
      DiagramDetectionPort diagramDetector) {

    /** Descargas de material.
     * @param courseContent descarga de transcripciones de Cursos (VIDEO)
     * @param objectDownload descarga el PDF por URL prefirmada (FILE, T17) */
    public record Downloads(
        CourseContentPort courseContent, ObjectDownloadPort objectDownload) { }
  }

  /** Colaboradores de extracción, indexado y reporte de fallos del worker.
   * @param jobs cola interna de trabajos
   * @param ingestion servicio de indexado
   * @param extractors extractores por tipo de material
   * @param failures descarte transaccional con su evento de aviso
   * @param metrics métricas de observabilidad RAG */
  public record Dependencies(
      RagIngestionJobRepository jobs,
      RagMaterialIndexer ingestion,
      Extractors extractors,
      RagIngestionFailureReporter failures,
      RagMetrics metrics) { }

  /** Opciones de ejecución del worker.
   * @param videoEnabled extracción de video habilitada
   * @param maxUploadBytes tope de bytes del documento
   * @param clock reloj inyectable
   * @param backoff espera antes de cada reintento */
  public record Options(
      boolean videoEnabled, long maxUploadBytes, Clock clock, List<Duration> backoff) { }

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

  /** Devuelve a la cola los trabajos que quedaron {@code RUNNING} sin cerrar, y
   * manda a DLQ los que además agotaron sus intentos, notificándolos a Tema 02.
   * Se corre en cada tick para que la recuperación no dependa de un reinicio. */
  private void recoverOrphanedJobs() {
    // PROCESSING_ERROR y no RETRIES_EXHAUSTED: el material puede ser válido,
    // lo que se agotó fueron los intentos de una plataforma que perdió al
    // worker. Avisar "reintentos agotados" induciría a Tema 02 a pedir al
    // docente que re-suba un archivo que en realidad está bien.
    // backoffFor(1): un huérfano ya esperó STALE_JOB_AFTER, así que el primer
    // peldaño del backoff basta para sacarlo del ciclo del tick.
    List<RagIngestionJob> discarded =
        failures.recoverAndReport(
            OffsetDateTime.now(clock).minus(STALE_JOB_AFTER), MAX_ATTEMPTS,
            backoffFor(1), PROCESSING_ERROR);
    if (!discarded.isEmpty()) {
      LOG.warn(
          "Ingesta RAG: {} trabajos RUNNING huérfanos descartados a DLQ",
          discarded.size());
    }
  }

  /** @param job trabajo reclamado */
  private void process(RagIngestionJob job) {
    metrics.markJobRunning();
    long start = System.nanoTime();
    LOG.info(
        "Ingesta RAG [jobId={}, type={}, requestId={}, traceparent={}]",
        job.id(),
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
    try {
      if (job.sourceType() == SourceType.VIDEO && !videoEnabled) {
        discardPermanently(
            job, job.attempts() + 1, "La extracción de video está deshabilitada", VIDEO_DISABLED);
        return;
      }
      Extraction extracted = extract(job);
      RagDocument document =
          extracted.bytes() == null
              ? ingestion.ingestText(job, extracted.pages())
              : ingestion.ingestText(job, extracted.pages(), extracted.bytes());
      if (!failures.completeAndReport(job, document)) {
        // Retirado mientras se indexaba: el listener ya cerró el trabajo.
        LOG.info("Ingesta terminada sobre un trabajo ya cerrado, sin resultado [jobId={}]",
            job.id());
        return;
      }
      metrics.recordJobStateTransition(RagJobState.SUCCEEDED);
      metrics.recordPagesExtracted(document.pageCount(), job.sourceType().name(), "text");
      metrics.recordChunksCreated(document.chunkCount(), job.sourceType().name());
      metrics.recordIngestionDuration(
          Duration.ofNanos(System.nanoTime() - start), job.sourceType().name(), "success");
      if (!document.active()) {
        // Shadow Indexing: la versión nueva quedó pendiente de activación manual.
        metrics.recordUnactivatedIndexAlert();
      }
    } catch (RuntimeException failure) {
      metrics.recordIngestionDuration(
          Duration.ofNanos(System.nanoTime() - start), job.sourceType().name(), "failure");
      handleFailure(job, failure);
    } finally {
      MDC.remove(TraceContext.REQUEST_ID_MDC_KEY);
      MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
      MDC.remove(TraceContext.COURSE_COHORT_ID_MDC_KEY);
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
    };
  }

  /** Descarga el PDF por la URL prefirmada, valida el descriptor declarado
   * (tipo y tamaño), la huella SHA-256 (#7606) y la firma binaria, y extrae
   * texto y páginas. Los jobs
   * anteriores al contrato de referencia (sin {@code mediaType}) siguen por el
   * Gateway con su ruta relativa, para no morir al desplegar (T17).
   * @param job trabajo FILE
   * @return las páginas extraídas y el binario descargado */
  private Extraction extractFile(RagIngestionJob job) {
    if (job.source().mediaType() == null) {
      return extractLegacyFile(job);
    }
    // Rechazo temprano por metadatos declarados, antes de descargar (T19).
    uploadValidator.validatePdfMediaType(job.source().mediaType());
    uploadValidator.validateDeclaredMaterialSize(job.source().sizeBytes());
    DownloadedObject downloaded =
        objectDownload.download(job.url(), job.traceparent(), job.requestId());
    // Antes de extraer: con la huella distinta no se indexa nada.
    uploadValidator.validateContentHash(job.source().contentHash(), downloaded.sha256());
    uploadValidator.validatePdfSignature(downloaded.bytes());
    return extractPdf(downloaded.bytes());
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
    return videoTranscript.extractTranscript(job.url());
  }

  /** @param job trabajo fallido
   * @param failure fallo capturado */
  private void handleFailure(RagIngestionJob job, RuntimeException failure) {
    if (failure instanceof RagMaterialIndexer.MaterialRemovedException) {
      // El listener ya dejó el trabajo en DEAD_LETTER al procesar la baja. No se
      // reintenta ni se emite evento: un INDEXING_FAILED por un material
      // deliberadamente retirado sería ruido para Tema 02.
      LOG.info("Ingesta abortada, el material fue dado de baja [jobId={}]", job.id());
      return;
    }
    int attempts = job.attempts() + 1;
    String errorCode = failureClassifier.lastErrorCode(failure);
    if (RagJobFailureClassifier.isQualityFailure(failure)) {
      // Material bajo el umbral de calidad (#3989/3995): es recuperable, no
      // terminal. Queda en FAILED para que se corrija y se reintente. No se
      // publica MATERIAL_INDEXING_FAILED: ese evento es exclusivo de los
      // fallos permanentes y este es reintentable; la
      // cohorte lo consulta por GET /rag/jobs y lo reintenta por la API.
      LOG.warn("Ingesta RAG: material bajo umbral de calidad, queda FAILED [jobId={}]", job.id());
      failures.reportFailed(job, attempts, errorCode, QUALITY_BELOW_THRESHOLD);
      return;
    }
    boolean transientFailure = failureClassifier.isTransient(failure);
    if (transientFailure && attempts < MAX_ATTEMPTS) {
      Duration wait = backoffFor(attempts);
      LOG.warn(
          "Ingesta transitoria, se reintenta en {} [jobId={}, attempts={}, code={}]",
          wait,
          job.id(),
          attempts,
          errorCode);
      jobs.requeue(job.id(), attempts, OffsetDateTime.now(clock).plus(wait), errorCode);
      metrics.recordJobStateTransition(RagJobState.QUEUED);
    } else {
      discardPermanently(
          job,
          attempts,
          errorCode,
          transientFailure
              ? RagJobFailureClassifier.exhaustedDetails(failure)
              : RagJobFailureClassifier.stableDetails(failure));
    }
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

  /** Payload del evento {@code MATERIAL_INDEXING_FAILED} (contrato de ingesta
   * por referencia con Tema 02, #7609).
   * @param materialId identidad del material en Cursos
   * @param version versión que falló
   * @param courseCohortId cohorte propietaria
   * @param failureReason uno de los ocho códigos del contrato, sin URL ni excepción */
  public record MaterialIndexingFailedPayload(
      String materialId,
      int version,
      UUID courseCohortId,
      MaterialIndexingFailureReason failureReason) { }

  /** Payload del evento {@code MATERIAL_INDEXED} (contrato de ingesta por
   * referencia con Tema 02, #7444).
   * @param materialId identidad del material en Cursos
   * @param version versión indexada
   * @param courseCohortId cohorte propietaria
   * @param chunkCount fragmentos indexados */
  public record MaterialIndexedPayload(
      String materialId, int version, UUID courseCohortId, int chunkCount) { }
}

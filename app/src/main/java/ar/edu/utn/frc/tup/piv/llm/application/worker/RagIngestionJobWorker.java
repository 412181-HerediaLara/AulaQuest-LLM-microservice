package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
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
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Worker de ingesta asíncrona de material del curso (HU 4477). Reclama
 * trabajos y, según el tipo, descarga y extrae el texto. Un fallo transitorio
 * se reprograma; uno permanente va a DLQ y emite
 * {@code COURSE_MATERIAL_INGESTION_FAILED}. */
@Component
public class RagIngestionJobWorker {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagIngestionJobWorker.class);

  /** eventType de plataforma del fallo permanente, hacia Tema 02. */
  static final String INGESTION_FAILED = "COURSE_MATERIAL_INGESTION_FAILED";

  /** Razón estable informada al emisor del evento. */
  static final String PERMANENT_ERROR = "PERMANENT_ERROR";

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

  /** details del evento cuando el material no supera el umbral de calidad. */
  static final String QUALITY_BELOW_THRESHOLD = "QUALITY_BELOW_THRESHOLD";

  /** Intentos máximos antes de descartar un trabajo transitorio en DLQ: un
   * primer intento más tres reintentos (US #4446). */
  private static final int MAX_ATTEMPTS = 4;

  /** Primer status HTTP de la familia 4xx (RFC 9110). */
  private static final int HTTP_CLIENT_ERROR_MIN = 400;

  /** Primer status HTTP fuera de la familia 4xx. */
  private static final int HTTP_CLIENT_ERROR_MAX = 500;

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

  /** Descarga binarios y transcripciones de Cursos por el Gateway (FILE/VIDEO). */
  private final CourseContentPort courseContent;

  /** Extrae la transcripción de subtítulos de un video (VIDEO). */
  private final VideoTranscriptPort videoTranscript;

  /** Extrae texto y páginas de un documento ofimático (FILE). */
  private final DocumentExtractionPort documentExtraction;

  /** Detecta y decodifica diagramas del PDF (FILE, #3989). */
  private final DiagramSignalEnricher diagramEnricher;

  /** Valida tamaño y firma de un documento descargado (FILE). */
  private final DocumentUploadValidator uploadValidator;

  /** Clasifica los fallos en transitorios o permanentes. */
  private final RagErrorClassifier classifier = new RagErrorClassifier();

  /** Descarta el trabajo y notifica el fallo a Tema 02 en una transacción. */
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
    this.courseContent = dependencies.extractors().courseContent();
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

  /** Extractores de texto por tipo de material.
   * @param urlExtraction extractor de enlaces (LINK)
   * @param courseContent descarga de Cursos (FILE/VIDEO)
   * @param videoTranscript subtítulos del proveedor (VIDEO)
   * @param documentExtraction extracción de documentos (FILE)
   * @param diagramDetector detección de diagramas del PDF (FILE, #3989) */
  public record Extractors(
      UrlExtractionPort urlExtraction,
      CourseContentPort courseContent,
      VideoTranscriptPort videoTranscript,
      DocumentExtractionPort documentExtraction,
      DiagramDetectionPort diagramDetector) { }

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
  @Scheduled(fixedDelayString = "${llm.rag.worker-delay-ms:5000}")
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
      jobs.markSucceeded(job.id(), document.id());
    } catch (RuntimeException failure) {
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

  /** Descarga el binario por el Gateway, lo valida y extrae texto y páginas.
   * @param job trabajo FILE
   * @return las páginas extraídas y el binario descargado */
  private Extraction extractFile(RagIngestionJob job) {
    byte[] bytes = courseContent.downloadDocument(job.url(), job.traceparent(), job.requestId());
    uploadValidator.validateContent(bytes, job.contentId());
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
      // reintenta ni se emite evento: un INGESTION_FAILED por un material
      // deliberadamente retirado sería ruido para Tema 02.
      LOG.info("Ingesta abortada, el material fue dado de baja [jobId={}]", job.id());
      return;
    }
    int attempts = job.attempts() + 1;
    String errorCode = lastErrorCode(failure);
    if (isQualityFailure(failure)) {
      // Material bajo el umbral de calidad (#3989/3995): es recuperable, no
      // terminal. Queda en FAILED para que se corrija y se reintente. No se
      // publica COURSE_MATERIAL_INGESTION_FAILED: ese evento es exclusivo de los
      // fallos permanentes (reason PERMANENT_ERROR) y este es reintentable; la
      // cohorte lo consulta por GET /rag/jobs y lo reintenta por la API.
      LOG.warn("Ingesta RAG: material bajo umbral de calidad, queda FAILED [jobId={}]", job.id());
      failures.reportFailed(job, attempts, errorCode, QUALITY_BELOW_THRESHOLD);
      return;
    }
    boolean transientFailure = isTransient(failure);
    if (transientFailure && attempts < MAX_ATTEMPTS) {
      Duration wait = backoffFor(attempts);
      LOG.warn(
          "Ingesta transitoria, se reintenta en {} [jobId={}, attempts={}, code={}]",
          wait,
          job.id(),
          attempts,
          errorCode);
      jobs.requeue(job.id(), attempts, OffsetDateTime.now(clock).plus(wait), errorCode);
    } else {
      discardPermanently(
          job, attempts, errorCode, transientFailure ? RETRIES_EXHAUSTED : stableDetails(failure));
    }
  }

  /** Código estable para {@code last_error}, sin mensajes de excepción, SQL ni
   * URLs: lo que se expone por {@code GET /rag/jobs} no debe filtrar detalles
   * internos (nombres de constraints, SQL, tokens del Gateway).
   * @param failure fallo capturado
   * @return código estable del tipo de fallo */
  private static String lastErrorCode(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause
          instanceof
          ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException) {
        return QUALITY_BELOW_THRESHOLD;
      }
      if (cause instanceof DataAccessException) {
        return "DATABASE_ERROR";
      }
    }
    return stableDetails(failure);
  }

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si conviene reintentar; {@code false} si va a DLQ */
  private boolean isTransient(RuntimeException failure) {
    // Los fallos de persistencia se deciden acá y no en RagErrorClassifier: Spring
    // traduce los errores de JDBC a sus propias excepciones y el dominio no puede
    // importarlas (AGENTS.md §4.B). Un deadlock, un lock agotado o un pool
    // saturado se curan solos; uno estructural (una restricción violada) consume
    // los cuatro intentos y cae igual a DLQ con su evento, así que darle el
    // presupuesto de reintentos a cualquiera no pierde nada.
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof DataAccessException) {
        return true;
      }
    }
    return classifier.isTransient(failure);
  }

  /** @param attempts intentos ya consumidos, incluyendo este
   * @return espera antes del siguiente intento. El último valor configurado se
   *     repite si la lista es más corta que el número de reintentos. */
  private Duration backoffFor(int attempts) {
    return backoff.get(Math.min(attempts, backoff.size()) - 1);
  }

  /** @param failure fallo que ya se decidió permanente
   * @return código estable para el campo {@code details} del evento. No incluye
   *     el mensaje de la excepción ni la URL, porque viaja a un topic consumido
   *     por Tema 02; el detalle crudo queda solo en {@code last_error}. */
  static String stableDetails(RuntimeException failure) {
    Throwable cause = failure;
    while (cause != null) {
      String code = codeFor(cause);
      if (code != null) {
        return code;
      }
      cause = cause.getCause();
    }
    return PROCESSING_ERROR;
  }

  private static String codeFor(Throwable failure) {
    return switch (failure) {
      case InvalidDocumentSourceException invalid -> INVALID_SOURCE;
      case TranscriptNotFoundException missing -> TRANSCRIPT_UNAVAILABLE;
      case HtmlExtractionException html -> isClientError(html.httpStatus()) ? SOURCE_REJECTED : SOURCE_UNREACHABLE;
      case CourseContentException content ->
          isClientError(content.httpStatus()) ? GATEWAY_REJECTED : GATEWAY_UNREACHABLE;
      default -> null;
    };
  }

  private static boolean isClientError(int httpStatus) {
    return httpStatus >= HTTP_CLIENT_ERROR_MIN && httpStatus < HTTP_CLIENT_ERROR_MAX;
  }

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si es un rechazo por calidad, recuperable (#3989/3996) */
  private static boolean isQualityFailure(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause
          instanceof
          ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException) {
        return true;
      }
    }
    return false;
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

  /** Payload del evento {@code COURSE_MATERIAL_INGESTION_FAILED} (contrato Tema 02).
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material
   * @param reason código estable del fallo
   * @param details código estable del tipo de fallo, sin URL ni excepción */
  public record MaterialIngestionFailedPayload(
      UUID courseCohortId, String contentId, String reason, String details) { }
}

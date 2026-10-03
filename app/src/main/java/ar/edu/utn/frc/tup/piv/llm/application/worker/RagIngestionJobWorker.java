package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptTextNormalizer;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.io.IOException;
import java.io.UncheckedIOException;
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
 * {@code COURSE_MATERIAL_INGESTION_FAILED}. */
@Component
public class RagIngestionJobWorker {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagIngestionJobWorker.class);

  /** eventType de plataforma del fallo permanente, hacia Tema 02. */
  static final String INGESTION_FAILED = "COURSE_MATERIAL_INGESTION_FAILED";

  /** Razón estable informada al emisor del evento. */
  static final String PERMANENT_ERROR = "PERMANENT_ERROR";

  /** Intentos máximos antes de descartar un trabajo transitorio en DLQ. */
  private static final int MAX_ATTEMPTS = 3;

  /** Espera base del backoff exponencial, en segundos. */
  private static final long BASE_BACKOFF_SECONDS = 30;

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

  /** Valida tamaño y firma de un documento descargado (FILE). */
  private final DocumentUploadValidator uploadValidator;

  /** Clasifica los fallos en transitorios o permanentes. */
  private final RagErrorClassifier classifier = new RagErrorClassifier();

  /** Publica el evento de fallo permanente hacia Tema 02. */
  private final KafkaEventProducer eventProducer;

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
    this.uploadValidator = new DocumentUploadValidator(options.maxUploadBytes());
    this.eventProducer = options.eventProducer();
    this.videoEnabled = options.videoEnabled();
  }

  /** Extractores de texto por tipo de material.
   * @param urlExtraction extractor de enlaces (LINK)
   * @param courseContent descarga de Cursos (FILE/VIDEO)
   * @param videoTranscript subtítulos del proveedor (VIDEO)
   * @param documentExtraction extracción de documentos (FILE) */
  public record Extractors(
      UrlExtractionPort urlExtraction,
      CourseContentPort courseContent,
      VideoTranscriptPort videoTranscript,
      DocumentExtractionPort documentExtraction) { }

  /** Colaboradores de extracción e indexado del worker.
   * @param jobs cola interna de trabajos
   * @param ingestion servicio de indexado
   * @param extractors extractores por tipo de material */
  public record Dependencies(
      RagIngestionJobRepository jobs, RagMaterialIndexer ingestion, Extractors extractors) { }

  /** Opciones de ejecución del worker.
   * @param eventProducer productor de eventos (outbox)
   * @param videoEnabled extracción de video habilitada
   * @param maxUploadBytes tope de bytes del documento */
  public record Options(
      KafkaEventProducer eventProducer, boolean videoEnabled, long maxUploadBytes) { }

  /** Procesa todos los trabajos listos, uno por uno, hasta vaciar la cola. */
  @Scheduled(fixedDelayString = "${llm.rag.worker-delay-ms:5000}")
  public void processNext() {
    Optional<RagIngestionJob> next = jobs.claimNextQueued();
    while (next.isPresent()) {
      process(next.get());
      next = jobs.claimNextQueued();
    }
  }

  /** @param job trabajo reclamado */
  private void process(RagIngestionJob job) {
    LOG.info(
        "Ingesta RAG [jobId={}, type={}, requestId={}, traceparent={}]",
        job.id(),
        job.sourceType(),
        job.requestId(),
        job.traceparent());
    // La correlación del job entra al MDC: el evento de fallo sale por el outbox
    // hereda su X-Request-Id y traceparent.
    if (job.requestId() != null) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, job.requestId());
    }
    if (job.traceparent() != null) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, job.traceparent());
    }
    try {
      if (job.sourceType() == SourceType.VIDEO && !videoEnabled) {
        discardPermanently(job, "VIDEO_DISABLED", "La extracción de video está deshabilitada");
        return;
      }
      List<ExtractedPage> pages = extract(job);
      RagDocument document = ingestion.ingestText(job, pages);
      jobs.markSucceeded(job.id(), document.id());
    } catch (RuntimeException failure) {
      handleFailure(job, failure);
    } finally {
      MDC.remove(TraceContext.REQUEST_ID_MDC_KEY);
      MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
    }
  }

  /** @param job trabajo a extraer
   * @return las páginas de texto extraídas según el tipo de material */
  private List<ExtractedPage> extract(RagIngestionJob job) {
    return switch (job.sourceType()) {
      case FILE -> extractFile(job);
      case LINK -> List.of(new ExtractedPage(1, urlExtraction.extractMainText(job.url())));
      case VIDEO -> List.of(new ExtractedPage(1, extractVideo(job)));
    };
  }

  /** Descarga el binario por el Gateway, lo valida y extrae texto y páginas.
   * @param job trabajo FILE
   * @return las páginas extraídas del documento */
  private List<ExtractedPage> extractFile(RagIngestionJob job) {
    byte[] bytes = courseContent.downloadDocument(job.url(), job.traceparent(), job.requestId());
    uploadValidator.validateContent(bytes, job.contentId());
    try {
      return documentExtraction.extractTextWithPages(bytes).pages();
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
    int attempts = job.attempts() + 1;
    String reason =
        failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName();
    if (classifier.isTransient(failure) && attempts < MAX_ATTEMPTS) {
      long delaySeconds = BASE_BACKOFF_SECONDS * (1L << (attempts - 1));
      LOG.warn("Ingesta transitoria, se reintenta [jobId={}, attempts={}]", job.id(), attempts);
      jobs.requeue(job.id(), attempts, OffsetDateTime.now().plusSeconds(delaySeconds), reason);
    } else {
      discardPermanently(job, reason, reason);
    }
  }

  /** Manda el trabajo a DLQ y emite el evento de fallo hacia Tema 02.
   * @param job trabajo a descartar
   * @param reason causa legible
   * @param details detalle para Tema 02 */
  private void discardPermanently(RagIngestionJob job, String reason, String details) {
    LOG.warn("Ingesta a Dead-Letter [jobId={}, reason={}]", job.id(), reason);
    jobs.markDeadLetter(job.id(), job.attempts() + 1, reason);
    eventProducer.enqueue(
        KafkaTopics.LLM_EVENTS,
        job.contentId(),
        INGESTION_FAILED,
        new MaterialIngestionFailedPayload(
            job.courseCohortId(), job.contentId(), PERMANENT_ERROR, details));
  }

  /** Payload del evento {@code COURSE_MATERIAL_INGESTION_FAILED} (contrato Tema 02).
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material
   * @param reason código estable del fallo
   * @param details detalle legible */
  public record MaterialIngestionFailedPayload(
      UUID courseCohortId, String contentId, String reason, String details) { }
}

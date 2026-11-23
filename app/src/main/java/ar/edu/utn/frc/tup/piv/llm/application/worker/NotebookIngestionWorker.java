package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookIngestionQueuePort.ChunkRow;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookIngestionQueuePort.Claim;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookUploads;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentPasswordProtectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlNestingTooDeepException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Lee las fuentes propias del cuaderno: extrae el texto, lo parte en
 * fragmentos, los vectoriza con el modelo de embeddings de la cohorte y los
 * guarda. No cuesta créditos al alumno: es una operación institucional. Un
 * fallo que puede pasar (red, embeddings) se reintenta con espera; uno de la
 * fuente (archivo dañado, con contraseña, sin texto) la deja fallida con un
 * motivo para el alumno. Varias instancias pueden correrlo a la vez. */
@Component
@ConditionalOnProperty(prefix = "llm.agent.notebook", name = "enabled", havingValue = "true")
public class NotebookIngestionWorker {
  /** Registro de diagnóstico; nunca incluye contenido del alumno. */
  private static final Logger LOG = LoggerFactory.getLogger(NotebookIngestionWorker.class);
  /** Motivo de una falla de la plataforma, que se puede reintentar. */
  static final String PLATFORM = "PLATFORM";
  /** Motivo de una fuente que no se puede leer como el tipo que declara. */
  private static final String INVALID_FILE = "INVALID_FILE";
  /** Intentos antes de dejar una fuente fallida. */
  private static final int MAX_ATTEMPTS = 4;
  /** Espera entre intentos: crece con cada uno. */
  private static final List<Duration> BACKOFF =
      List.of(Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofMinutes(5));
  /** Cuánto vale el reclamo de una fuente antes de que otro worker la retome. */
  private static final Duration LEASE = Duration.ofMinutes(10);
  /** Plazo de vectorizar todos los fragmentos de una fuente. */
  private static final Duration EMBEDDING_TIMEOUT = Duration.ofMinutes(2);

  /** Cola de fuentes por leer. */
  private final NotebookIngestionQueuePort queue;
  /** Lectura de archivos. */
  private final DocumentExtractionPort documents;
  /** Lectura opcional de páginas web y videos. */
  private final Extractors extractors;
  /** Partición en fragmentos. */
  private final TextChunker chunker;
  /** Vectorización con el modelo de la cohorte. */
  private final EmbeddingInvocationService embeddings;
  /** Organización de la fila que se procesa. */
  private final OrganizationScopeContext organizations;
  /** Cuenta los fragmentos con instrucciones para el modelo. */
  private NotebookInstructionScreen instructions = new NotebookInstructionScreen(new AgentMentionMetrics());

  /** Lectores de páginas, videos y archivos HTML.
   * @param pages lector de páginas web, si está habilitado
   * @param videos lector de videos, si está habilitado
   * @param html lector de archivos y notas HTML, o {@code null} si no hay */
  public record Extractors(ObjectProvider<UrlExtractionPort> pages,
      ObjectProvider<VideoTranscriptPort> videos, HtmlDocumentExtractionPort html) {
    /** Sin lector de HTML: un archivo o una nota HTML queda fallida.
     * @param pagesParam lector de páginas web, si está habilitado
     * @param videosParam lector de videos, si está habilitado */
    public Extractors(ObjectProvider<UrlExtractionPort> pagesParam, ObjectProvider<VideoTranscriptPort> videosParam) {
      this(pagesParam, videosParam, null);
    }
  }

  /** @param queueParam cola de fuentes por leer
   * @param documentsParam lectura de archivos
   * @param extractorsParam lectores de páginas y videos
   * @param chunkerParam partición en fragmentos
   * @param embeddingsParam vectorización
   * @param organizationsParam organización de la fila */
  public NotebookIngestionWorker(NotebookIngestionQueuePort queueParam,
      DocumentExtractionPort documentsParam, Extractors extractorsParam, TextChunker chunkerParam,
      EmbeddingInvocationService embeddingsParam, OrganizationScopeContext organizationsParam) {
    this.queue = queueParam;
    this.documents = documentsParam;
    this.extractors = extractorsParam;
    this.chunker = chunkerParam;
    this.embeddings = embeddingsParam;
    this.organizations = organizationsParam;
  }

  /** Cuenta en métricas las fuentes con instrucciones para el modelo; sin
   * registro de métricas no cuenta nada.
   * @param metricsParam métricas de los guardarraíles del cuaderno */
  @Autowired(required = false)
  public void useMetrics(AgentMentionMetrics metricsParam) {
    this.instructions = new NotebookInstructionScreen(metricsParam);
  }

  /** Procesa una fuente por vuelta. */
  @Scheduled(fixedDelayString = "${llm.agent.notebook.worker-delay-ms:5000}")
  public void poll() {
    try {
      processNext();
    } catch (RuntimeException unexpected) {
      LOG.warn("Cuaderno: falló una vuelta del worker [motivo={}]", unexpected.getClass().getSimpleName());
    }
  }

  /** @return si había una fuente para leer */
  public boolean processNext() {
    var claimed = queue.claimNext(LEASE);
    if (claimed.isEmpty()) {
      return false;
    }
    Claim claim = claimed.get();
    // La traza de la subida entra al MDC: el Gateway la exige para vectorizar.
    try (var ignored = organizations.bindOrganization(claim.organizationId());
        var unused = WorkerCorrelation.bind(queue.uploadTrace(claim.source().id()),
            claim.source().courseCohortId())) {
      try {
        read(claim);
      } catch (RuntimeException | IOException failure) {
        close(claim, failure);
      }
    }
    return true;
  }

  private void read(Claim claim) throws IOException {
    NotebookSource source = claim.source();
    List<ExtractedPage> extracted = extract(claim);
    int chars = extracted.stream().mapToInt(page -> page.text() == null ? 0 : page.text().strip().length()).sum();
    if (chars < NotebookUploads.MIN_TEXT_CHARS) {
      throw new NotebookReadException(withoutText(source));
    }
    List<DocumentChunk> chunks = chunker.createChunks(source.courseCohortId(), source.id(), source.name(), extracted);
    if (chunks.isEmpty()) {
      throw new NotebookReadException(withoutText(source));
    }
    instructions.count(source.id(), chunks);
    // Institucional: sin alumno en la atribución, no se le cobra nada.
    var attribution = new AiCallAttribution(AiCallDomain.RAG, source.courseCohortId(), null);
    List<EmbeddingResult> vectors = AiCallScope.with(attribution, () -> embeddings.embedBatch(
        chunks.stream().map(DocumentChunk::contentText).toList(), EMBEDDING_TIMEOUT, attribution));
    List<ChunkRow> rows = new java.util.ArrayList<>(chunks.size());
    for (int i = 0; i < chunks.size(); i++) {
      DocumentChunk chunk = chunks.get(i);
      rows.add(new ChunkRow(chunk.pageNumber(), i, chunk.contentText(), vectors.get(i).vector()));
    }
    String model = vectors.isEmpty() ? null : vectors.get(0).model();
    if (!queue.complete(source.id(), claim.token(), rows, model)) {
      LOG.info("Cuaderno: la fuente {} se borró o la tomó otro worker mientras se leía", source.id());
    }
  }

  private List<ExtractedPage> extract(Claim claim) throws IOException {
    NotebookSource source = claim.source();
    return switch (source.kind()) {
      // Un PDF generado se lee como un archivo: sus bytes los deja el worker de PDF.
      case FILE, NOTE, PDF -> {
        if (claim.bytes() == null) {
          throw new NotebookReadException(INVALID_FILE);
        }
        yield readBytes(claim);
      }
      case LINK -> List.of(new ExtractedPage(1, extractors.pages().getObject().extractMainText(source.sourceUrl())));
      case VIDEO -> List.of(new ExtractedPage(1, extractors.videos().getObject().extractTranscript(source.sourceUrl())));
    };
  }

  // Tika no acepta HTML: se lee con el extractor por secciones del material.
  private List<ExtractedPage> readBytes(Claim claim) throws IOException {
    if (SupportedMediaTypes.isHtml(claim.mediaType())) {
      if (extractors.html() == null) {
        throw new NotebookReadException(INVALID_FILE);
      }
      return extractors.html().extract(claim.bytes());
    }
    return documents.extractTextWithPages(claim.bytes()).pages();
  }

  // Una nota sin texto no es un escaneo: se le pide al alumno que escriba más.
  private static String withoutText(NotebookSource source) {
    return source.kind() == NotebookSourceKind.NOTE ? "NOTE_TOO_SHORT" : "IMAGE_WITHOUT_TEXT";
  }

  private void close(Claim claim, Exception failure) {
    String code = codeOf(failure);
    boolean retryable = NotebookFailure.isRetryable(code);
    LOG.warn("Cuaderno: no se pudo leer una fuente [sourceId={}, intento={}, motivo={}, codigo={}]",
        claim.source().id(), claim.attempts(), failure.getClass().getSimpleName(), code);
    if (retryable && claim.attempts() < MAX_ATTEMPTS) {
      Duration wait = BACKOFF.get(Math.min(claim.attempts(), BACKOFF.size()) - 1);
      queue.retryLater(claim.source().id(), claim.token(), wait);
    } else {
      // Si se puede reintentar se conservan los bytes: el alumno puede pedirlo.
      queue.fail(claim.source().id(), claim.token(), code, retryable);
    }
  }

  /** @param failure lo que falló al leer
   * @return el motivo interno, que {@link NotebookFailure} traduce para el alumno */
  static String codeOf(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      String code = codeOfCause(cause);
      if (code != null) {
        return code;
      }
    }
    return PLATFORM;
  }

  private static String codeOfCause(Throwable cause) {
    if (cause instanceof NotebookReadException read) {
      return read.code();
    }
    if (cause instanceof DocumentPasswordProtectedException) {
      return "DOCUMENT_PASSWORD_PROTECTED";
    }
    // Antes que su superclase: un HTML anidado de más no es un archivo dañado.
    if (cause instanceof HtmlNestingTooDeepException) {
      return "QUALITY_CHECK_FAILED";
    }
    if (cause instanceof InvalidDocumentSourceException invalid) {
      String message = invalid.getMessage() == null ? "" : invalid.getMessage().toLowerCase(Locale.ROOT);
      return message.contains("protegido con contrasena") ? "DOCUMENT_PASSWORD_PROTECTED" : INVALID_FILE;
    }
    if (cause instanceof TranscriptNotFoundException) {
      return "TRANSCRIPT_UNAVAILABLE";
    }
    if (cause instanceof HtmlExtractionException html) {
      boolean spa = html.getCause() != null && html.getCause().getMessage() != null
          && html.getCause().getMessage().startsWith("SPA_REQUIRES_JAVASCRIPT:");
      return spa ? "SPA_REQUIRES_JAVASCRIPT" : "SOURCE_UNREACHABLE";
    }
    return cause instanceof IOException ? INVALID_FILE : null;
  }

  /** Una fuente que no sirve por su contenido, no por la plataforma. */
  static final class NotebookReadException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** Motivo interno. */
    private final String reason;

    NotebookReadException(String reasonParam) {
      super(reasonParam);
      this.reason = reasonParam;
    }

    String code() {
      return reason;
    }
  }
}

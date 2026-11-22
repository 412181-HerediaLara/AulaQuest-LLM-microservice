package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** Servicio de ingesta de manuales. */
@Service
public class HelpManualIngestionService {

  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpManualIngestionService.class);

  /** Largo máximo del nombre de archivo (columna file_name). */
  private static final int MAX_FILE_NAME_CHARS = 255;

  /** KB por MB. */
  private static final int BYTES_PER_MEGABYTE = 1_048_576;

  /** Repositorio manuales. */
  private final HelpManualRepositoryPort manualRepository;

  /** Motivo fijo para errores inesperados; el detalle queda solo en el log. */
  private static final String UNEXPECTED_FAILURE_MESSAGE =
      "Error interno al indexar; ver los logs con el id del manual ";

  /** Mensaje cuando el rol ya tiene una indexación en curso. */
  private static final String BUSY_MESSAGE =
      "Ya hay un manual indexándose para este rol. Esperá a que termine y volvé a subir.";

  /** Lector del PDF y de su estructura. */
  private final HelpManualReader reader;

  /** Vectorizador de los bloques. */
  private final HelpManualEmbedder embedder;

  /** Activa el manual indexado y registra sus fallos. */
  private final HelpManualActivator activator;

  /** Ejecutor de la indexación en segundo plano. */
  private final Executor indexingExecutor;

  /** Camino Markdown de la ingesta. */
  private final HelpMarkdownIngestion markdownIngestion;

  /**
   * @param manualRepositoryParam repositorio de manuales
   * @param readerParam lector del PDF
   * @param embedderParam vectorizador
   * @param activatorParam activa el manual indexado y registra sus fallos
   * @param indexingExecutorParam ejecutor de indexación
   * @param markdownIngestionParam camino Markdown de la ingesta
   */
  public HelpManualIngestionService(
      HelpManualRepositoryPort manualRepositoryParam,
      HelpManualReader readerParam,
      HelpManualEmbedder embedderParam,
      HelpManualActivator activatorParam,
      @Qualifier("helpIndexingExecutor") Executor indexingExecutorParam,
      HelpMarkdownIngestion markdownIngestionParam) {
    this.manualRepository = manualRepositoryParam;
    this.reader = readerParam;
    this.embedder = embedderParam;
    this.activator = activatorParam;
    this.indexingExecutor = indexingExecutorParam;
    this.markdownIngestion = markdownIngestionParam;
  }

  /** Recibe un PDF o un ZIP Markdown, lo valida igual y lo indexa aparte.
   * @param pdfBytes bytes del PDF o del ZIP, según su firma
   * @param fileName nombre del archivo
   * @param target audiencia, alcance y organización
   * @param uploadedBy usuario que sube
   * @return manual en INDEXING
   */
  public HelpManual submit(
      byte[] pdfBytes,
      String fileName,
      HelpManualTarget target,
      UUID uploadedBy) {
    if (HelpMarkdownIngestion.isZip(pdfBytes)) {
      return submitMarkdown(pdfBytes, fileName, target, uploadedBy);
    }
    validateSize(pdfBytes);
    if (manualRepository.existsIndexing(target.audience(), target.organizationId())) {
      throw new HelpManualConflictException(BUSY_MESSAGE);
    }
    // Después del 409: no se abre el PDF si la subida igual se va a rechazar.
    // Portada, estructura y reporte se validan en el pedido, como en el ZIP.
    HelpManualReader.Read read = reader.read(pdfBytes, target.audience());
    HelpManual manual = withoutPdf(register(pdfBytes, read, fileName, target, uploadedBy));
    List<HelpParsedFeature> features = read.parsed().features();
    enqueue(manual, () -> index(manual, features));
    return manual;
  }

  // Encola la indexación conservando el contexto de log del pedido.
  private void enqueue(HelpManual manual, Runnable task) {
    Map<String, String> logContext = MDC.getCopyOfContextMap();
    try {
      indexingExecutor.execute(() -> runWithContext(logContext, task));
    } catch (RejectedExecutionException e) {
      activator.fail(manual.id(), "No se pudo encolar la indexación: el servicio está deteniéndose");
      throw e;
    }
  }

  // Camino Markdown: se valida en el pedido; los embeddings van en segundo plano.
  private HelpManual submitMarkdown(byte[] zip, String fileName, HelpManualTarget target, UUID uploadedBy) {
    requireWithinMaxSize(zip.length);
    if (manualRepository.existsIndexing(target.audience(), target.organizationId())) {
      throw new HelpManualConflictException(BUSY_MESSAGE);
    }
    HelpMarkdownIngestion.Prepared prepared = markdownIngestion.prepare(zip, target.audience());
    // Manual e imágenes van juntos: sin INDEXING huérfano.
    HelpManual registered = markdownIngestion.registerWithImages(
        () -> registerMarkdown(prepared, zip.length, fileName, target, uploadedBy), prepared);
    HelpManual manual = withoutPdf(registered);
    // Solo las guías van a la cola: las imágenes ya guardadas no quedan retenidas.
    List<HelpParsedFeature> features = prepared.features();
    enqueue(manual, () -> index(manual, features));
    return manual;
  }

  private HelpManual registerMarkdown(HelpMarkdownIngestion.Prepared prepared, long zipSize, String fileName,
      HelpManualTarget target, UUID uploadedBy) {
    int version = manualRepository.nextVersion(target.audience(), target.organizationId());
    HelpManual manual = new HelpManual(
        UUID.randomUUID(), target.scope(), target.organizationId(), target.audience(), version,
        HelpManualStatus.INDEXING, shortName(fileName), zipSize, 0, 0,
        prepared.markdown().getBytes(StandardCharsets.UTF_8), null, uploadedBy,
        Instant.now(), null, HelpSourceFormat.MARKDOWN, prepared.report());
    return saveRegistered(manual, target);
  }

  // Indexa un manual ya validado, PDF o Markdown: solo vectoriza y activa.
  private void index(HelpManual manual, List<HelpParsedFeature> features) {
    UUID manualId = manual.id();
    guarded(manualId, () -> {
      // El reloj del reaper corre desde que la tarea arranca, no desde que se encoló.
      manualRepository.touchProgress(manualId, Instant.now());
      List<HelpManualChunk> embedded = embedder.embed(manualId, manual.uploadedBy(), HelpManualActivator.toChunks(manualId, features));
      activator.activate(manual, manual.pageCount(), embedded, features, manual.uploadedBy());
      LOG.info("Manual activado [id={}, aud={}, ver={}, formato={}]", manualId, manual.audience(), manual.version(),
          manual.sourceFormat());
    });
  }

  // Un fallo de la indexación deja el manual en FAILED con su motivo.
  private void guarded(UUID manualId, Runnable work) {
    try {
      work.run();
    } catch (HelpManualConflictException | HelpPdfValidationException e) {
      activator.fail(manualId, e.getMessage());
    } catch (RuntimeException e) {
      LOG.error("Fallo la indexación del manual {}", manualId, e);
      activator.fail(manualId, UNEXPECTED_FAILURE_MESSAGE + manualId);
    }
  }

  private void requireWithinMaxSize(long length) {
    if (length > reader.maxFileSizeBytes()) {
      throw new HelpPdfTooLargeException(
          "El archivo excede el tamaño máximo de " + (reader.maxFileSizeBytes() / BYTES_PER_MEGABYTE) + " MB");
    }
  }

  // Conserva el contexto de log del pedido (traceparent, X-Request-Id).
  private void runWithContext(Map<String, String> logContext, Runnable task) {
    if (logContext != null) {
      MDC.setContextMap(logContext);
    }
    try {
      task.run();
    } finally {
      MDC.clear();
    }
  }

  // file_name es VARCHAR(255): se recorta, conservando la extensión.
  private String shortName(String fileName) {
    if (fileName.length() <= MAX_FILE_NAME_CHARS) {
      return fileName;
    }
    String extension = fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf") ? ".pdf" : "";
    return fileName.substring(0, MAX_FILE_NAME_CHARS - extension.length()) + extension;
  }

  // Copia del manual sin los bytes del PDF.
  private HelpManual withoutPdf(HelpManual manual) {
    return new HelpManual(
        manual.id(), manual.scope(), manual.organizationId(), manual.audience(), manual.version(),
        manual.status(), manual.fileName(), manual.fileSizeBytes(), manual.pageCount(),
        manual.chunkCount(), new byte[0], manual.failureReason(), manual.uploadedBy(),
        manual.createdAt(), manual.activatedAt(), manual.sourceFormat(), manual.report());
  }

  private void validateSize(byte[] pdfBytes) {
    if (pdfBytes == null || pdfBytes.length == 0) {
      throw new HelpPdfValidationException("El archivo PDF está vacío");
    }
    requireWithinMaxSize(pdfBytes.length);
    // Antes de registrar: si no es PDF, 400 y no ocupa el turno.
    HelpPdfExtractor.requirePdfSignature(pdfBytes);
  }

  // Registra la versión en INDEXING; si otra carga ganó la versión, 409.
  // El reporte se guarda al registrar, como en Markdown: se ve desde el 202.
  private HelpManual register(byte[] pdfBytes, HelpManualReader.Read read, String fileName, HelpManualTarget target,
      UUID uploadedBy) {
    int version = manualRepository.nextVersion(target.audience(), target.organizationId());
    HelpManual manual = new HelpManual(
        UUID.randomUUID(), target.scope(), target.organizationId(), target.audience(), version,
        HelpManualStatus.INDEXING, shortName(fileName), pdfBytes.length,
        read.pageCount(), 0, pdfBytes, null, uploadedBy, Instant.now(), null, HelpSourceFormat.PDF,
        read.parsed().report());
    return saveRegistered(manual, target);
  }

  // Guarda el manual en INDEXING; si otra carga ganó la versión, 409.
  private HelpManual saveRegistered(HelpManual manual, HelpManualTarget target) {
    try {
      manualRepository.save(manual);
    } catch (DuplicateKeyException e) {
      throw new HelpManualConflictException(HelpManualActivator.CONFLICT_MESSAGE, e);
    }
    // El intento fallido anterior se borra cuando el nuevo ya está registrado.
    manualRepository.findAll(target.audience(), HelpManualStatus.FAILED, target.organizationId())
        .forEach(failed -> manualRepository.deleteById(failed.id()));
    return manual;
  }
}

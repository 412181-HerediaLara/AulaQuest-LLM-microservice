package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceTitle;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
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
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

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

  /** Error cuando el PDF no sigue la estructura esperada. */
  private static final String STRUCTURE_ERROR = "El manual no sigue la estructura esperada: cada funcionalidad"
      + " debe empezar con un título numerado (ej. 12.1 Título) y tener los cinco apartados"
      + " (1. Lógica del Sistema y Reglas de Negocio, 2. Ubicación en la Interfaz,"
      + " 3. Procedimiento Paso a Paso, 4. Resultado Esperado y Estados del Sistema,"
      + " 5. Errores Comunes, Límites y Reversibilidad).";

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

  /** Camino Markdown de la ingesta (null si no se configuró). */
  private final HelpMarkdownIngestion markdownIngestion;

  /**
   * @param manualRepositoryParam repositorio de manuales
   * @param contentStoreParam fragmentos y rutas del manual
   * @param readerParam lector del PDF
   * @param embedderParam vectorizador
   * @param transactionManagerParam gestor de transacciones
   * @param indexingExecutorParam ejecutor de indexación (solo manuales PDF)
   */
  public HelpManualIngestionService(
      HelpManualRepositoryPort manualRepositoryParam,
      HelpManualContentStore contentStoreParam,
      HelpManualReader readerParam,
      HelpManualEmbedder embedderParam,
      PlatformTransactionManager transactionManagerParam,
      Executor indexingExecutorParam) {
    this(manualRepositoryParam, readerParam, embedderParam,
        new HelpManualActivator(manualRepositoryParam, contentStoreParam, transactionManagerParam),
        indexingExecutorParam, null);
  }

  /**
   * @param manualRepositoryParam repositorio de manuales
   * @param readerParam lector del PDF
   * @param embedderParam vectorizador
   * @param activatorParam activa el manual indexado y registra sus fallos
   * @param indexingExecutorParam ejecutor de indexación
   * @param markdownIngestionParam camino Markdown (null: solo manuales PDF)
   */
  @Autowired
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

  /** Recibe un PDF o un paquete Markdown (ZIP) y lo indexa en segundo plano.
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
    if (markdownIngestion != null && HelpMarkdownIngestion.isZip(pdfBytes)) {
      return submitMarkdown(pdfBytes, fileName, target, uploadedBy);
    }
    validateSize(pdfBytes);
    if (manualRepository.existsIndexing(target.audience(), target.organizationId())) {
      throw new HelpManualConflictException(BUSY_MESSAGE);
    }
    // Después del 409: no se abre el PDF si la subida igual se va a rechazar.
    requireMatchingAudience(pdfBytes, target.audience());
    HelpManual manual = withoutPdf(register(pdfBytes, fileName, target, uploadedBy));
    AtomicReference<byte[]> pending = new AtomicReference<>(pdfBytes);
    enqueue(manual, () -> index(manual, pending));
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
    HelpManual registered = activator.inTransaction(() -> {
      HelpManual saved = registerMarkdown(prepared, zip.length, fileName, target, uploadedBy);
      markdownIngestion.storeImages(saved.id(), prepared);
      return saved;
    });
    HelpManual manual = withoutPdf(registered);
    // Solo las guías van a la cola: las imágenes ya guardadas no quedan retenidas.
    List<HelpParsedFeature> features = prepared.features();
    enqueue(manual, () -> indexMarkdown(manual, features));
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

  // Indexa un manual Markdown: solo vectoriza; no hay páginas que leer.
  private void indexMarkdown(HelpManual manual, List<HelpParsedFeature> features) {
    UUID manualId = manual.id();
    guarded(manualId, () -> {
      manualRepository.touchProgress(manualId, Instant.now());
      List<HelpManualChunk> embedded = embedder.embed(manualId, manual.uploadedBy(), HelpManualActivator.toChunks(manualId, features));
      activator.activate(manual, 0, embedded, features, manual.uploadedBy());
      LOG.info("Manual Markdown activado [id={}, aud={}, ver={}]", manualId, manual.audience(), manual.version());
    });
  }

  // Un fallo de la indexación deja el manual en FAILED con su motivo.
  private void guarded(UUID manualId, Runnable work) {
    try {
      work.run();
    } catch (HelpManualConflictException | HelpPdfExtractionException | HelpPdfValidationException e) {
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

  // Indexa un manual registrado; un fallo lo deja en FAILED con su motivo.
  private void index(HelpManual manual, AtomicReference<byte[]> pending) {
    UUID manualId = manual.id();
    guarded(manualId, () -> {
      // El reloj del reaper corre desde que la tarea arranca, no desde que se encoló.
      manualRepository.touchProgress(manualId, Instant.now());
      List<HelpExtractedPage> pages = extractPages(pending);
      manualRepository.updateCounts(manualId, pages.size(), 0);
      manualRepository.touchProgress(manualId, Instant.now());
      List<HelpParsedFeature> parsedFeatures = parseOrFail(pages);
      List<HelpManualChunk> rawChunks = HelpManualActivator.toChunks(manualId, parsedFeatures);
      List<HelpManualChunk> embedded = embedder.embed(manualId, manual.uploadedBy(), rawChunks);
      activator.activate(manual, pages.size(), embedded, parsedFeatures, manual.uploadedBy());
      LOG.info("Manual activado [id={}, aud={}, ver={}]", manualId, manual.audience(), manual.version());
    });
  }

  // El PDF se suelta al extraer el texto, antes de los embeddings.
  private List<HelpExtractedPage> extractPages(AtomicReference<byte[]> pending) {
    return reader.pages(pending.getAndSet(null));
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

  // El título de portada no puede contradecir la audiencia elegida.
  // Sin título reconocible, o con títulos de dos audiencias, también se rechaza.
  private void requireMatchingAudience(byte[] pdfBytes, HelpAudience chosen) {
    HelpAudience declared = HelpAudienceTitle.declaredIn(reader.coverText(pdfBytes)).orElseThrow(
        () -> new HelpPdfValidationException(
            "La portada debe decir «MANUAL DE AYUDA PARA ESTUDIANTES / DOCENTES / GESTORES / ADMINISTRADORES»"));
    if (declared != chosen) {
      throw new HelpPdfValidationException(
          "El manual está dirigido a " + declared + " pero se eligió la audiencia " + chosen);
    }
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
  private HelpManual register(byte[] pdfBytes, String fileName, HelpManualTarget target, UUID uploadedBy) {
    int version = manualRepository.nextVersion(target.audience(), target.organizationId());
    HelpManual manual = new HelpManual(
        UUID.randomUUID(), target.scope(), target.organizationId(), target.audience(), version,
        HelpManualStatus.INDEXING, shortName(fileName), pdfBytes.length,
        0, 0, pdfBytes, null, uploadedBy, Instant.now(), null, HelpSourceFormat.PDF, null);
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

  private List<HelpParsedFeature> parseOrFail(List<HelpExtractedPage> pages) {
    List<HelpParsedFeature> features = reader.features(pages);
    if (features.isEmpty()) {
      throw new HelpPdfExtractionException(STRUCTURE_ERROR);
    }
    return features;
  }
}
